package id.arunika.autofish;

import id.arunika.autofish.BaitLogic.BaitHudState;
import id.arunika.autofish.BaitLogic.BaitRefillPhase;
import id.arunika.autofish.BaitLogic.HudFormat;
import id.arunika.autofish.BaitLogic.MagicRodBait;
import id.arunika.autofish.BaitLogic.RefillStepOutput;
import id.arunika.autofish.BaitLogic.RefillTickInput;
import id.arunika.autofish.BaitLogic.RefillTransition;
import id.arunika.autofish.BaitLogic.SlotStackCount;
import id.arunika.autofish.FishingMath.BobberEstimate;
import id.arunika.autofish.FishingMath.NearbyPlayer;
import id.arunika.autofish.FishingMath.OtherBobber;
import id.arunika.autofish.FishingMath.SoundOwner;
import id.arunika.autofish.FishingMath.Vec3d;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Client-side AutoFish engine: sound + live entity bobber attribution,
 * ballistic water targeting, Magic Fishing Rod auto-refill bait, and HUD overlay.
 */
public final class AutoFishEngine {
    private static final int IDLE_AUTO_CAST_TICKS = 20;
    private static final int AWAITING_THROW_TICKS = 16;
    private static final int CAST_GRACE_TICKS = 25;
    private static final int AIM_MEMORY_TICKS = 12;
    private static final int OUT_OF_WATER_SETTLE_TICKS = 12;
    private static final int LOST_HOOK_GRACE_TICKS = 10;
    private static final int OTHER_BOBBER_TTL_TICKS = 20 * 60;
    private static final double PLAYER_SCAN_XZ = 24.0;
    private static final double PLAYER_SCAN_Y = 12.0;
    private static final int MAX_SOUND_QUEUE = 32;

    private static final Identifier SOUND_SPLASH = Identifier.withDefaultNamespace("entity.fishing_bobber.splash");
    private static final Identifier SOUND_THROW = Identifier.withDefaultNamespace("entity.fishing_bobber.throw");
    private static final Identifier SOUND_RETRIEVE = Identifier.withDefaultNamespace("entity.fishing_bobber.retrieve");

    private enum SoundKind {
        SPLASH,
        THROW,
        RETRIEVE
    }

    private enum PendingAction {
        NONE,
        REEL_CATCH,
        REEL_RESET,
        CAST
    }

    private record CapturedSound(SoundKind kind, Vec3d pos) {
    }

    private record AimSnapshot(Vec3d eye, float yaw, float pitch, int ttl) {
    }

    private record PredictedLanding(Vec3d pos, boolean inWater) {
    }

    private record MagicBaitStepResult(Integer clickSlot, boolean blockCast) {
    }

    private static final ConcurrentLinkedQueue<CapturedSound> SOUND_QUEUE = new ConcurrentLinkedQueue<>();

    private static boolean holdingRod = false;
    private static boolean prevUseDown = false;
    private static AimSnapshot pendingAim = null;
    private static int selfClickTicks = 0;
    private static int awaitingThrowTicks = 0;
    private static int idleReadyTicks = 0;
    private static BobberEstimate myBobber = null;
    private static boolean hadLiveHook = false;
    private static final List<OtherBobber> OTHER_BOBBERS = new ArrayList<>();
    private static volatile boolean entityClearPending = false;
    private static boolean splashPending = false;
    private static int catchDelayRemaining = 0;
    private static int castGraceTicks = 0;
    private static int recastTicks = 0;
    private static int outOfWaterTicks = 0;
    private static int lostHookTicks = 0;
    private static int manualCooldownTicks = 0;
    private static boolean activelyFishingSession = false;
    /** [tahan] Jeda sesudah menarik kail saat tas penuh; tanpa ini tiap tick ada klik baru selama server belum membalas. */
    private static final int HOLD_REEL_TICKS = 30;
    private static int holdReelCooldown = 0;
    private static int noticeTicks = 0;
    private static int catches = 0;
    private static BaitRefillPhase baitRefill = new BaitRefillPhase.Idle();
    private static BaitHudState baitHud = new BaitHudState.None();

    private AutoFishEngine() {
    }

    public static void onGameMessage(Component message, boolean overlay) {
        if (overlay || message == null) {
            return;
        }
        StorageRun.onGameMessage(message.getString());
        if (FishingMath.isEntityClearMessage(message.getString())) {
            entityClearPending = true;
        }
    }

    private static int bobberTtlTicks(AutoFishConfig config) {
        int patience = config != null ? config.patienceSeconds : 45;
        return Math.max(20 * 200, (patience + 20) * 20);
    }

    public static void onSoundPlayed(Identifier id, double x, double y, double z) {
        if (id == null) {
            return;
        }
        SoundKind kind;
        if (SOUND_SPLASH.equals(id)) {
            kind = SoundKind.SPLASH;
        } else if (SOUND_THROW.equals(id)) {
            kind = SoundKind.THROW;
        } else if (SOUND_RETRIEVE.equals(id)) {
            kind = SoundKind.RETRIEVE;
        } else {
            return;
        }

        if (SOUND_QUEUE.size() < MAX_SOUND_QUEUE) {
            SOUND_QUEUE.offer(new CapturedSound(kind, new Vec3d(x, y, z)));
        }
    }

    public static void onEndClientTick(Minecraft client) {
        AutoFishConfig config = AutoFishClient.CONFIG;
        if (config == null) {
            return;
        }

        while (AutoFishClient.TOGGLE_KEY.consumeClick()) {
            config.enabled = !config.enabled;
            config.saveDefault();
            noticeTicks = 60;
            idleReadyTicks = 0;
            if (!config.enabled) {
                splashPending = false;
                catchDelayRemaining = 0;
                recastTicks = 0;
                activelyFishingSession = false;
            }
        }

        while (AutoFishClient.OPEN_CONFIG_KEY.consumeClick()) {
            if (client.gui.screen() == null) {
                client.gui.setScreen(new AutoFishConfigScreen(null));
            }
        }

        LocalPlayer player = client.player;
        ClientLevel level = client.level;
        MultiPlayerGameMode gameMode = client.gameMode;
        if (player == null || level == null || gameMode == null) {
            resetTransientState();
            StorageRun.reset();
            SOUND_QUEUE.clear();
            return;
        }

        if (client.isPaused()) {
            SOUND_QUEUE.clear();
            return;
        }

        List<CapturedSound> drained = drainSounds();

        // [auto-storage] Selama putaran penyimpanan berjalan, mesin pancing diam total.
        if (StorageRun.isActive()) {
            StorageRun.tick(client, config, player, gameMode, true, false, false, false);
            if (!StorageRun.isActive()) {
                resumeAfterStorage(config);
            }
            return;
        }

        InteractionHand rodHand = findRodHand(player);
        boolean holdingRodHand = rodHand != null;
        boolean containerUiOpen = (client.gui.screen() instanceof AbstractContainerScreen<?>)
                || (player.containerMenu != player.inventoryMenu);
        boolean isCreativeOrSpec = player.isCreative() || player.isSpectator();
        boolean useDown = client.gui.screen() == null && client.options.keyUse.isDown();

        boolean justPressedUse = useDown && !prevUseDown;
        prevUseDown = useDown;

        boolean effectiveHoldingRod = holdingRodHand || baitRefill.isActive();
        holdingRod = effectiveHoldingRod;

        List<NearbyPlayer> nearby = holdingRodHand
                ? scanNearbyPlayers(level, player)
                : List.of();
        decayTimers(nearby);

        boolean clearBroadcasted = entityClearPending;
        entityClearPending = false;

        if (!effectiveHoldingRod) {
            resetNotHoldingRod();
            return;
        }

        Vec3 pPos = player.position();
        Vec3 pEye = player.getEyePosition();
        Vec3d playerPos = new Vec3d(pPos.x, pPos.y, pPos.z);
        Vec3d eye = new Vec3d(pEye.x, pEye.y, pEye.z);
        float yaw = player.getYRot();
        float pitch = player.getXRot();

        if (justPressedUse) {
            idleReadyTicks = 0;
            if (hadLiveHook || myBobber != null) {
                activelyFishingSession = false;
                manualCooldownTicks = 30;
            } else if (config.enabled) {
                activelyFishingSession = true;
                manualCooldownTicks = 0;
            }
            pendingAim = new AimSnapshot(eye, yaw, pitch, AIM_MEMORY_TICKS);
        }

        boolean bobberVanished = syncLiveBobbers(level, player, config);

        Vec3d localCenter = FishingMath.playerCenter(playerPos);
        boolean crowded = !OTHER_BOBBERS.isEmpty() || nearby.stream().anyMatch(NearbyPlayer::holdingRod);

        for (CapturedSound s : drained) {
            switch (s.kind()) {
                case THROW -> handleThrowSound(level, player, config, s.pos(), localCenter, eye, yaw, pitch, nearby);
                case RETRIEVE -> handleRetrieveSound(s.pos(), localCenter, useDown, nearby);
                case SPLASH -> handleSplashSound(config, s.pos(), playerPos, crowded);
            }
        }

        if (castGraceTicks > 0) {
            castGraceTicks--;
        }

        if (clearBroadcasted && config.enabled && holdingRodHand && !isCreativeOrSpec) {
            OTHER_BOBBERS.clear();
            boolean shouldAutoRetry = activelyFishingSession || myBobber != null || hadLiveHook
                    || (player.fishing != null && !player.fishing.isRemoved());
            myBobber = null;
            hadLiveHook = false;
            splashPending = false;
            catchDelayRemaining = 0;
            castGraceTicks = 0;
            awaitingThrowTicks = 0;
            outOfWaterTicks = 0;
            lostHookTicks = 0;
            idleReadyTicks = 0;
            if (shouldAutoRetry && manualCooldownTicks == 0 && !useDown) {
                activelyFishingSession = true;
                recastTicks = Math.max(1, config.retryDelayTicks);
            }
        } else if (bobberVanished && config.enabled && holdingRodHand && !isCreativeOrSpec
                && activelyFishingSession && manualCooldownTicks == 0 && !useDown && recastTicks == 0) {
            recastTicks = Math.max(1, config.retryDelayTicks);
        }

        // [auto-storage] recastTicks > 0 ikut dihitung memancing: sesudah menarik kail, sesi lama ditandai berhenti
        // oleh suara tarikan dan baru hidup lagi saat kail dilempar.
        StorageRun.Gate gate = StorageRun.tick(client, config, player, gameMode,
                holdingRodHand && (activelyFishingSession || recastTicks > 0),
                isLineOut(player), config.autoRefillBait && baitHud instanceof BaitHudState.NoBait,
                baitRefill.isActive());
        if (gate == StorageRun.Gate.BUSY) {
            return;
        }

        MagicBaitStepResult baitStep = stepMagicBait(
                config,
                player,
                rodHand,
                containerUiOpen,
                isCreativeOrSpec,
                useDown
        );

        PendingAction action = PendingAction.NONE;
        if (gate == StorageRun.Gate.HOLD) {
            // [tahan] Tas penuh: tarik kail kalau masih di luar, jangan melempar lagi.
            idleReadyTicks = 0;
            if (holdReelCooldown > 0) {
                holdReelCooldown--;
            } else if (player.fishing != null && !player.fishing.isRemoved()) {
                holdReelCooldown = HOLD_REEL_TICKS;
                action = splashPending ? PendingAction.REEL_CATCH : PendingAction.REEL_RESET;
            }
        } else if (config.enabled && !containerUiOpen && !isCreativeOrSpec) {
            holdReelCooldown = 0;
            int patienceTicks = Math.max(5, config.patienceSeconds) * 20;
            if (recastTicks > 1) {
                recastTicks--;
            } else if (recastTicks == 1) {
                if (!baitStep.blockCast() && !useDown) {
                    action = PendingAction.CAST;
                }
            } else if (splashPending) {
                if (catchDelayRemaining > 0) {
                    catchDelayRemaining--;
                } else {
                    action = PendingAction.REEL_CATCH;
                }
            } else if (outOfWaterTicks >= OUT_OF_WATER_SETTLE_TICKS) {
                action = (player.fishing != null && !player.fishing.isRemoved())
                        ? PendingAction.REEL_RESET
                        : PendingAction.CAST;
            } else if (FishingMath.isBobberStale(myBobber, patienceTicks)) {
                if (!baitStep.blockCast()) {
                    action = (player.fishing != null && !player.fishing.isRemoved())
                            ? PendingAction.REEL_RESET
                            : PendingAction.CAST;
                }
            } else if (config.idleAutoCast
                    && !baitStep.blockCast()
                    && myBobber == null
                    && awaitingThrowTicks == 0
                    && !useDown) {
                idleReadyTicks++;
                if (idleReadyTicks >= IDLE_AUTO_CAST_TICKS) {
                    PredictedLanding landing = predictBobberLanding(level, player, eye, yaw, pitch);
                    if (landing != null && landing.inWater()) {
                        action = PendingAction.CAST;
                    } else {
                        idleReadyTicks = IDLE_AUTO_CAST_TICKS / 2;
                    }
                }
            } else {
                idleReadyTicks = 0;
            }
        } else {
            idleReadyTicks = 0;
        }

        if (baitStep.clickSlot() != null) {
            InventoryMenu menu = player.inventoryMenu;
            if (menu.slots.size() >= 46 && baitStep.clickSlot() >= 0 && baitStep.clickSlot() < menu.slots.size()) {
                gameMode.handleContainerInput(
                        menu.containerId,
                        baitStep.clickSlot(),
                        0,
                        ContainerInput.PICKUP,
                        player
                );
            }
            return;
        }

        if (rodHand == null || action == PendingAction.NONE || containerUiOpen || isCreativeOrSpec) {
            return;
        }

        InteractionResult res = gameMode.useItem(player, rodHand);
        if (res.consumesAction()) {
            McCompat.swing(player, rodHand);
            if (action == PendingAction.CAST) {
                myBobber = null;
                hadLiveHook = false;
                splashPending = false;
                catchDelayRemaining = 0;
                recastTicks = 0;
                outOfWaterTicks = 0;
                lostHookTicks = 0;
                idleReadyTicks = 0;
                activelyFishingSession = true;
                castGraceTicks = CAST_GRACE_TICKS;
                selfClickTicks = AIM_MEMORY_TICKS;
                awaitingThrowTicks = AWAITING_THROW_TICKS;
                pendingAim = new AimSnapshot(eye, yaw, pitch, AIM_MEMORY_TICKS);
            } else {
                splashPending = false;
                catchDelayRemaining = 0;
                myBobber = null;
                hadLiveHook = false;
                outOfWaterTicks = 0;
                lostHookTicks = 0;
                idleReadyTicks = 0;
                activelyFishingSession = true;
                recastTicks = Math.max(2, config.retryDelayTicks);
                if (action == PendingAction.REEL_CATCH) {
                    catches++;
                }
            }
        } else {
            if (action == PendingAction.REEL_CATCH || action == PendingAction.REEL_RESET) {
                splashPending = false;
                catchDelayRemaining = 0;
                outOfWaterTicks = 0;
            } else if (action == PendingAction.CAST) {
                idleReadyTicks = IDLE_AUTO_CAST_TICKS / 2;
            }
        }
    }

    public static void renderHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        Minecraft client = Minecraft.getInstance();
        AutoFishConfig config = AutoFishClient.CONFIG;
        if (client.player == null || config == null || client.gui.hud.isHidden()) {
            return;
        }
        if (!holdingRod && noticeTicks == 0) {
            return;
        }

        HudFormat hud = BaitLogic.formatHud(config.enabled, catches, baitHud, config.showBaitHud);
        String storage = StorageRun.hudText();
        if (storage != null) {
            hud = new HudFormat(hud.text() + " | " + storage, StorageRun.isActive() ? 0xFF55EEFF : 0xFFFF8844);
        }
        int w = client.font.width(hud.text()) + 6;
        int h = 12;
        int x = 6;
        int y = 6;
        graphics.fill(x, y, x + w, y + h, 0x78000000);
        graphics.text(client.font, hud.text(), x + 3, y + 2, hud.argbColor(), true);
    }

    private static boolean isLineOut(LocalPlayer player) {
        return (player.fishing != null && !player.fishing.isRemoved()) || myBobber != null || awaitingThrowTicks > 0;
    }

    /** [auto-storage] Lanjut memancing: lempar lagi sesudah jeda biasa. */
    private static void resumeAfterStorage(AutoFishConfig config) {
        splashPending = false;
        catchDelayRemaining = 0;
        idleReadyTicks = 0;
        myBobber = null;
        hadLiveHook = false;
        entityClearPending = false;
        if (holdingRod && (activelyFishingSession || recastTicks > 0)) {
            recastTicks = Math.max(2, config.retryDelayTicks);
        }
    }

    private static List<CapturedSound> drainSounds() {
        if (SOUND_QUEUE.isEmpty()) {
            return List.of();
        }
        List<CapturedSound> out = new ArrayList<>();
        CapturedSound s;
        while ((s = SOUND_QUEUE.poll()) != null) {
            out.add(s);
        }
        return out;
    }

    private static void resetTransientState() {
        holdingRod = false;
        prevUseDown = false;
        entityClearPending = false;
        noticeTicks = 0;
        selfClickTicks = 0;
        manualCooldownTicks = 0;
        OTHER_BOBBERS.clear();
        resetNotHoldingRod();
    }

    private static void resetNotHoldingRod() {
        splashPending = false;
        catchDelayRemaining = 0;
        recastTicks = 0;
        castGraceTicks = 0;
        awaitingThrowTicks = 0;
        idleReadyTicks = 0;
        outOfWaterTicks = 0;
        lostHookTicks = 0;
        activelyFishingSession = false;
        myBobber = null;
        hadLiveHook = false;
        pendingAim = null;
        baitRefill = new BaitRefillPhase.Idle();
        baitHud = new BaitHudState.None();
    }

    private static InteractionHand findRodHand(LocalPlayer player) {
        if (player.getItemInHand(InteractionHand.MAIN_HAND).is(Items.FISHING_ROD)) {
            return InteractionHand.MAIN_HAND;
        }
        if (player.getItemInHand(InteractionHand.OFF_HAND).is(Items.FISHING_ROD)) {
            return InteractionHand.OFF_HAND;
        }
        return null;
    }

    private static List<NearbyPlayer> scanNearbyPlayers(ClientLevel level, LocalPlayer local) {
        List<NearbyPlayer> out = new ArrayList<>();
        int localId = local.getId();
        Vec3 lp = local.position();

        for (AbstractClientPlayer other : level.players()) {
            if (other.getId() == localId) {
                continue;
            }
            Vec3 pos = other.position();
            if (Math.abs(pos.x - lp.x) > PLAYER_SCAN_XZ
                    || Math.abs(pos.z - lp.z) > PLAYER_SCAN_XZ
                    || Math.abs(pos.y - lp.y) > PLAYER_SCAN_Y) {
                continue;
            }
            Vec3 eye = other.getEyePosition();
            boolean otherHoldingRod = other.getItemInHand(InteractionHand.MAIN_HAND).is(Items.FISHING_ROD)
                    || other.getItemInHand(InteractionHand.OFF_HAND).is(Items.FISHING_ROD);
            out.add(new NearbyPlayer(
                    other.getId(),
                    FishingMath.playerCenter(new Vec3d(pos.x, pos.y, pos.z)),
                    new Vec3d(eye.x, eye.y, eye.z),
                    other.getYRot(),
                    other.getXRot(),
                    otherHoldingRod
            ));
        }
        return out;
    }

    private static boolean syncLiveBobbers(ClientLevel level, LocalPlayer player, AutoFishConfig config) {
        for (Entity entity : level.entitiesForRendering()) {
            if (entity instanceof FishingHook fh && !fh.isRemoved()) {
                var owner = fh.getPlayerOwner();
                if (owner != null && owner != player) {
                    Vec3 fp = fh.position();
                    FishingMath.upsertOtherBobber(
                            OTHER_BOBBERS,
                            new OtherBobber(owner.getId(), new Vec3d(fp.x, fp.y, fp.z), OTHER_BOBBER_TTL_TICKS)
                    );
                }
            }
        }

        FishingHook myHook = player.fishing;
        if (myHook != null && !myHook.isRemoved()) {
            Vec3 fp = myHook.position();
            Vec3d pos = new Vec3d(fp.x, fp.y, fp.z);
            boolean inWater = myHook.isInWater() || waterSurfaceAt(level, pos) != null;
            int age = (myBobber != null) ? myBobber.ageTicks() : 0;
            myBobber = new BobberEstimate(pos, inWater, age, bobberTtlTicks(config));
            hadLiveHook = true;
            lostHookTicks = 0;
            if (config.enabled) {
                activelyFishingSession = true;
            }
            if (!inWater && castGraceTicks == 0 && awaitingThrowTicks == 0) {
                double velSq = myHook.getDeltaMovement().lengthSqr();
                if (myHook.onGround() || velSq < 0.0025) {
                    outOfWaterTicks++;
                } else {
                    outOfWaterTicks = 0;
                }
            } else {
                outOfWaterTicks = 0;
            }
            return false;
        }

        outOfWaterTicks = 0;
        if (hadLiveHook && castGraceTicks == 0 && awaitingThrowTicks == 0 && recastTicks == 0) {
            myBobber = null;
            hadLiveHook = false;
            splashPending = false;
            catchDelayRemaining = 0;
            lostHookTicks = 0;
            return true;
        }
        if (!hadLiveHook && myBobber != null && castGraceTicks == 0 && awaitingThrowTicks == 0 && recastTicks == 0) {
            lostHookTicks++;
            if (lostHookTicks >= LOST_HOOK_GRACE_TICKS) {
                myBobber = null;
                splashPending = false;
                catchDelayRemaining = 0;
                lostHookTicks = 0;
                return true;
            }
        } else {
            lostHookTicks = 0;
        }
        return false;
    }

    private static void decayTimers(List<NearbyPlayer> nearby) {
        if (noticeTicks > 0) {
            noticeTicks--;
        }
        if (selfClickTicks > 0) {
            selfClickTicks--;
        }
        if (manualCooldownTicks > 0) {
            manualCooldownTicks--;
        }
        if (awaitingThrowTicks > 0) {
            awaitingThrowTicks--;
        }
        if (pendingAim != null) {
            int nextTtl = pendingAim.ttl() - 1;
            pendingAim = (nextTtl <= 0)
                    ? null
                    : new AimSnapshot(pendingAim.eye(), pendingAim.yaw(), pendingAim.pitch(), nextTtl);
        }
        if (myBobber != null) {
            int nextTtl = myBobber.ttl() - 1;
            myBobber = (nextTtl <= 0)
                    ? null
                    : myBobber.withAgeAndTtl(myBobber.ageTicks() + 1, nextTtl);
        }
        OTHER_BOBBERS.removeIf(b -> {
            if (b.ttl() <= 1) {
                return true;
            }
            if (b.ownerId() != null) {
                for (NearbyPlayer p : nearby) {
                    if (p.id() == b.ownerId() && !p.holdingRod()) {
                        return true;
                    }
                }
            }
            return false;
        });
        for (int i = 0; i < OTHER_BOBBERS.size(); i++) {
            OtherBobber b = OTHER_BOBBERS.get(i);
            OTHER_BOBBERS.set(i, b.withTtl(b.ttl() - 1));
        }
    }

    private static void handleThrowSound(
            ClientLevel level,
            LocalPlayer player,
            AutoFishConfig config,
            Vec3d soundPos,
            Vec3d localCenter,
            Vec3d eye,
            float yaw,
            float pitch,
            List<NearbyPlayer> nearby
    ) {
        SoundOwner owner = FishingMath.classifySoundOwner(soundPos, localCenter, selfClickTicks, nearby);
        if (owner instanceof SoundOwner.Local) {
            castGraceTicks = CAST_GRACE_TICKS;
            splashPending = false;
            catchDelayRemaining = 0;
            selfClickTicks = 0;
            awaitingThrowTicks = 0;
            idleReadyTicks = 0;
            outOfWaterTicks = 0;
            lostHookTicks = 0;
            if (config.enabled) {
                activelyFishingSession = true;
            }

            AimSnapshot aim = pendingAim != null
                    ? pendingAim
                    : new AimSnapshot(eye, yaw, pitch, 0);
            pendingAim = null;
            PredictedLanding landing = predictBobberLanding(level, player, aim.eye(), aim.yaw(), aim.pitch());
            if (landing != null && player.fishing == null) {
                myBobber = new BobberEstimate(landing.pos(), landing.inWater(), 0, bobberTtlTicks(config));
            }
        } else if (owner instanceof SoundOwner.Other(NearbyPlayer other)) {
            PredictedLanding landing = predictBobberLanding(level, player, other.eye(), other.yaw(), other.pitch());
            if (landing != null) {
                FishingMath.upsertOtherBobber(
                        OTHER_BOBBERS,
                        new OtherBobber(other.id(), landing.pos(), OTHER_BOBBER_TTL_TICKS)
                );
            }
        }
    }

    private static void handleRetrieveSound(
            Vec3d soundPos,
            Vec3d localCenter,
            boolean useDown,
            List<NearbyPlayer> nearby
    ) {
        SoundOwner owner = FishingMath.classifySoundOwner(soundPos, localCenter, selfClickTicks, nearby);
        if (owner instanceof SoundOwner.Local) {
            boolean wasOurClick = selfClickTicks > 0 && !useDown;
            splashPending = false;
            catchDelayRemaining = 0;
            awaitingThrowTicks = 0;
            idleReadyTicks = 0;
            outOfWaterTicks = 0;
            lostHookTicks = 0;
            myBobber = null;
            hadLiveHook = false;
            if (!wasOurClick) {
                activelyFishingSession = false;
                manualCooldownTicks = 30;
            }
        } else if (owner instanceof SoundOwner.Other(NearbyPlayer other)) {
            OTHER_BOBBERS.removeIf(b -> Integer.valueOf(other.id()).equals(b.ownerId()));
        }
    }

    private static void handleSplashSound(
            AutoFishConfig config,
            Vec3d soundPos,
            Vec3d playerPos,
            boolean crowded
    ) {
        boolean accepted = FishingMath.isSplashForLocal(
                soundPos, playerPos, myBobber, OTHER_BOBBERS, crowded, config.validRange);
        if (accepted) {
            if (config.enabled && castGraceTicks == 0 && recastTicks == 0 && !splashPending) {
                splashPending = true;
                catchDelayRemaining = Math.max(0, config.catchDelayTicks);
            }
        } else if (crowded
                && (myBobber == null || FishingMath.distSq(soundPos, myBobber.pos()) > FishingMath.LEARN_OTHER_MIN_DIST_SQ)) {
            FishingMath.upsertOtherBobber(
                    OTHER_BOBBERS,
                    new OtherBobber(null, soundPos, OTHER_BOBBER_TTL_TICKS)
            );
        }
    }

    private static Double waterSurfaceAt(ClientLevel level, Vec3d pos) {
        int bx = (int) Math.floor(pos.x());
        int by = (int) Math.floor(pos.y());
        int bz = (int) Math.floor(pos.z());

        BlockPos bp = new BlockPos(bx, by, bz);
        var fluid = level.getFluidState(bp);
        if (fluid.isEmpty()) {
            return null;
        }
        if (level.getBlockState(bp).is(Blocks.LAVA)) {
            return null;
        }

        float fh = fluid.getHeight(level, bp);
        if (fh <= 0.0f) {
            return null;
        }

        for (int i = 0; i < 4 && fh >= 0.99f; i++) {
            BlockPos abovePos = new BlockPos(bx, by + 1, bz);
            var aboveFluid = level.getFluidState(abovePos);
            if (aboveFluid.isEmpty() || level.getBlockState(abovePos).is(Blocks.LAVA)) {
                break;
            }
            float aboveH = aboveFluid.getHeight(level, abovePos);
            if (aboveH <= 0.0f) {
                break;
            }
            by++;
            fh = aboveH;
        }
        return (double) by + (double) fh;
    }

    private static PredictedLanding predictBobberLanding(
            ClientLevel level,
            Entity clipEntity,
            Vec3d eye,
            float yaw,
            float pitch
    ) {
        double px = eye.x();
        double py = eye.y() - 0.1;
        double pz = eye.z();

        Vec3d vel = FishingMath.castInitialVelocity(yaw, pitch);
        double vx = vel.x();
        double vy = vel.y();
        double vz = vel.z();

        for (int step = 0; step < 100; step++) {
            Double surfaceY = waterSurfaceAt(level, new Vec3d(px, py, pz));
            if (surfaceY != null) {
                return new PredictedLanding(new Vec3d(px, surfaceY, pz), true);
            }

            double nx = px + vx;
            double ny = py + vy;
            double nz = pz + vz;

            Vec3 from = new Vec3(px, py, pz);
            Vec3 to = new Vec3(nx, ny, nz);
            BlockHitResult hit = level.clip(new ClipContext(
                    from,
                    to,
                    ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,
                    clipEntity
            ));

            if (hit.getType() != HitResult.Type.MISS) {
                Vec3 h = hit.getLocation();
                double hx = h.x;
                double hy = h.y;
                double hz = h.z;
                double dx = hx - px;
                double dy = hy - py;
                double dz = hz - pz;
                double d2 = dx * dx + dy * dy + dz * dz;
                double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
                px += dx * 0.9;
                py += dy * 0.9;
                pz += dz * 0.9;
                if (speed > 1e-6) {
                    double scale = Math.min(d2, speed);
                    vx = (vx / speed) * scale;
                    vy = (vy / speed) * scale;
                    vz = (vz / speed) * scale;
                }
                if (vx * vx + vy * vy + vz * vz < 1e-4) {
                    return new PredictedLanding(new Vec3d(px, py, pz), false);
                }
            } else {
                px = nx;
                py = ny;
                pz = nz;
            }

            vy -= 0.03;
            vx *= 0.92;
            vy *= 0.92;
            vz *= 0.92;
        }
        return null;
    }

    private static MagicBaitStepResult stepMagicBait(
            AutoFishConfig config,
            LocalPlayer player,
            InteractionHand rodHand,
            boolean containerUiOpen,
            boolean isCreativeOrSpec,
            boolean useDown
    ) {
        InventoryMenu menu = player.inventoryMenu;
        if (menu == null || menu.slots.size() < 46) {
            baitHud = new BaitHudState.None();
            return new MagicBaitStepResult(null, baitRefill.isActive());
        }

        int selectedHotbar = player.getInventory().getSelectedSlot();
        Integer trackedRodSlot = baitRefill.trackedRodSlot();
        boolean hotbarMoved = trackedRodSlot != null
                && trackedRodSlot != 45
                && (36 + selectedHotbar != trackedRodSlot);

        ItemStack carried = menu.getCarried();
        if (baitRefill.isActive()
                && (!config.enabled
                || !config.autoRefillBait
                || containerUiOpen
                || isCreativeOrSpec
                || hotbarMoved)) {
            if (!containerUiOpen && !isCreativeOrSpec && MagicRodInspector.isFishPellet(carried)) {
                int fallback = switch (baitRefill) {
                    case BaitRefillPhase.WaitPickup wp -> wp.pelletSlot();
                    case BaitRefillPhase.WaitLoad wl -> wl.pelletSlot();
                    case BaitRefillPhase.RecoverSwap rs -> rs.pelletSlot();
                    case BaitRefillPhase.ReturnLeftover rl -> rl.returnSlot();
                    default -> 9;
                };
                baitRefill = new BaitRefillPhase.ReturnLeftover(fallback, 1);
            } else {
                baitRefill = new BaitRefillPhase.Idle();
            }
        }

        Integer activeRodSlot = baitRefill.trackedRodSlot();
        if (activeRodSlot == null) {
            if (rodHand == InteractionHand.MAIN_HAND && selectedHotbar >= 0 && selectedHotbar <= 8) {
                activeRodSlot = 36 + selectedHotbar;
            } else if (rodHand == InteractionHand.OFF_HAND) {
                activeRodSlot = 45;
            }
        }

        if (activeRodSlot == null || activeRodSlot < 0 || activeRodSlot >= menu.slots.size()) {
            baitHud = new BaitHudState.None();
            return new MagicBaitStepResult(null, baitRefill.isActive());
        }

        ItemStack rodSlotStack = menu.slots.get(activeRodSlot).getItem();
        MagicRodBait rodSlotBait = MagicRodInspector.inspectMagicRod(rodSlotStack);
        boolean rodSlotIsPellet = MagicRodInspector.isFishPellet(rodSlotStack);

        boolean carriedIsNone = carried.isEmpty();
        boolean carriedIsPellet = !carriedIsNone && MagicRodInspector.isFishPellet(carried);
        boolean carriedIsMagicRod = !carriedIsNone && MagicRodInspector.inspectMagicRod(carried) != null;

        boolean needScan = baitRefill.isActive()
                || (rodSlotBait != null
                && (rodSlotBait.count() <= config.refillBaitThreshold || rodSlotBait.count() <= 5));

        boolean hasPellets = false;
        Integer bestPelletSlot = null;
        Integer fallbackReturnSlot = null;

        if (needScan) {
            int maxPelletStack = Math.max(1, Items.DYE.brown().getDefaultMaxStackSize());
            Integer preferredSlot = switch (baitRefill) {
                case BaitRefillPhase.WaitPickup wp -> wp.pelletSlot();
                case BaitRefillPhase.WaitLoad wl -> wl.pelletSlot();
                case BaitRefillPhase.RecoverSwap rs -> rs.pelletSlot();
                case BaitRefillPhase.ReturnLeftover rl -> rl.returnSlot();
                default -> null;
            };

            List<SlotStackCount> pelletCandidates = new ArrayList<>();
            Integer partialMain = null;
            Integer partialHotbar = null;
            Integer emptyMain = null;
            Integer emptyHotbar = null;

            for (int slot = 9; slot <= 45; slot++) {
                if (slot == activeRodSlot) {
                    continue;
                }
                ItemStack st = menu.slots.get(slot).getItem();
                if (st.isEmpty()) {
                    if (Integer.valueOf(slot).equals(preferredSlot)) {
                        fallbackReturnSlot = slot;
                    } else if (slot <= 35 && emptyMain == null) {
                        emptyMain = slot;
                    } else if (slot >= 36 && slot <= 44 && emptyHotbar == null) {
                        emptyHotbar = slot;
                    }
                } else if (MagicRodInspector.isFishPellet(st)) {
                    int count = st.getCount();
                    pelletCandidates.add(new SlotStackCount(slot, count));
                    if (count < maxPelletStack) {
                        if (Integer.valueOf(slot).equals(preferredSlot)) {
                            fallbackReturnSlot = slot;
                        } else if (slot <= 35 && partialMain == null) {
                            partialMain = slot;
                        } else if (slot >= 36 && slot <= 44 && partialHotbar == null) {
                            partialHotbar = slot;
                        }
                    }
                }
            }

            hasPellets = !pelletCandidates.isEmpty();
            int needed = rodSlotBait != null
                    ? Math.max(0, rodSlotBait.max() - rodSlotBait.count())
                    : 64;
            bestPelletSlot = BaitLogic.selectPelletSlot(pelletCandidates, needed);
            if (fallbackReturnSlot == null) {
                if (partialMain != null) {
                    fallbackReturnSlot = partialMain;
                } else if (emptyMain != null) {
                    fallbackReturnSlot = emptyMain;
                } else if (partialHotbar != null) {
                    fallbackReturnSlot = partialHotbar;
                } else {
                    fallbackReturnSlot = emptyHotbar;
                }
            }
        }

        Integer pendingClick = null;
        if (!containerUiOpen && !isCreativeOrSpec) {
            boolean bobberActive = myBobber != null || awaitingThrowTicks > 0 || selfClickTicks > 0;
            boolean canStartRefill = config.enabled
                    && config.autoRefillBait
                    && !bobberActive
                    && carriedIsNone
                    && !useDown;

            RefillTickInput tickInput = new RefillTickInput(
                    activeRodSlot,
                    selectedHotbar,
                    rodSlotBait,
                    rodSlotIsPellet,
                    carriedIsNone,
                    carriedIsPellet,
                    carriedIsMagicRod,
                    bestPelletSlot,
                    fallbackReturnSlot,
                    canStartRefill,
                    config.refillBaitThreshold
            );

            RefillTransition transition = BaitLogic.advanceBaitRefill(baitRefill, tickInput);
            baitRefill = transition.nextPhase();
            if (transition.output() instanceof RefillStepOutput.ClickSlot(int slot)) {
                pendingClick = slot;
            } else if (transition.output() instanceof RefillStepOutput.Completed) {
                recastTicks = Math.max(recastTicks, 6);
                idleReadyTicks = 0;
            }
        }

        if (baitRefill.isActive()) {
            baitHud = new BaitHudState.Refilling();
        } else if (rodSlotBait != null) {
            if (rodSlotBait.count() == 0 && !(config.enabled && config.autoRefillBait && hasPellets)) {
                baitHud = new BaitHudState.NoBait();
            } else {
                baitHud = new BaitHudState.Bait(
                        rodSlotBait.count(),
                        rodSlotBait.max(),
                        rodSlotBait.count() <= 5 && !hasPellets
                );
            }
        } else {
            baitHud = new BaitHudState.None();
        }

        boolean blockCast = pendingClick != null
                || baitRefill.isActive()
                || !carriedIsNone
                || (rodSlotBait != null && rodSlotBait.count() == 0);
        return new MagicBaitStepResult(pendingClick, blockCast);
    }
}
