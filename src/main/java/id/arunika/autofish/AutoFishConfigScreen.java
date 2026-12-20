package id.arunika.autofish;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;

/**
 * Vanilla-styled settings screen for AutoFish, ClearLag auto-retry, timing/range sliders,
 * and Magic Rod bait refill, accessible via Mod Menu or a configurable keybind.
 */
public final class AutoFishConfigScreen extends Screen {
    private static final int COL_W = 166;
    private static final int COL_GAP = 8;
    private static final int ROW_H = 20;
    private static final int ROW_STEP = 24;

    private final Screen parent;
    private final AutoFishConfig config;

    public AutoFishConfigScreen(Screen parent) {
        super(Component.translatable("autofish.config.title"));
        this.parent = parent;
        this.config = AutoFishClient.CONFIG != null
                ? AutoFishClient.CONFIG
                : AutoFishConfig.loadDefault();
    }

    @Override
    protected void init() {
        boolean twoCol = this.width >= (COL_W * 2 + COL_GAP + 24);
        int leftX = twoCol ? (this.width - (COL_W * 2 + COL_GAP)) / 2 : (this.width - Math.min(220, this.width - 24)) / 2;
        int colW = twoCol ? COL_W : Math.min(220, this.width - 24);
        int rightX = twoCol ? leftX + COL_W + COL_GAP : leftX;
        int y = Math.max(28, this.height / 2 - 90);

        addToggle(leftX, y, colW, "autofish.config.enabled", "autofish.config.enabled.tooltip",
                config.enabled, v -> config.enabled = v);
        addToggle(rightX, twoCol ? y : y + ROW_STEP, colW, "autofish.config.auto_refill_bait", "autofish.config.auto_refill_bait.tooltip",
                config.autoRefillBait, v -> config.autoRefillBait = v);

        int r1 = twoCol ? y + ROW_STEP : y + ROW_STEP * 2;
        addToggle(leftX, r1, colW, "autofish.config.show_bait_hud", "autofish.config.show_bait_hud.tooltip",
                config.showBaitHud, v -> config.showBaitHud = v);
        addToggle(rightX, twoCol ? r1 : y + ROW_STEP * 3, colW, "autofish.config.idle_auto_cast", "autofish.config.idle_auto_cast.tooltip",
                config.idleAutoCast, v -> config.idleAutoCast = v);

        int r2 = twoCol ? y + ROW_STEP * 2 : y + ROW_STEP * 4;
        addSlider(leftX, r2, colW, 63, "autofish.config.refill_bait_threshold.tooltip",
                () -> config.refillBaitThreshold,
                step -> config.refillBaitThreshold = step,
                step -> Component.translatable("autofish.config.refill_bait_threshold",
                        step == 0
                                ? Component.translatable("autofish.config.refill_bait_threshold.empty")
                                : Component.literal(Integer.toString(step))));

        addSlider(rightX, twoCol ? r2 : y + ROW_STEP * 5, colW, 175, "autofish.config.patience_time.tooltip",
                () -> Math.max(0, Math.min(175, config.patienceSeconds - 5)),
                step -> config.patienceSeconds = 5 + step,
                step -> Component.translatable("autofish.config.patience_time", Integer.toString(5 + step)));

        int r3 = twoCol ? y + ROW_STEP * 3 : y + ROW_STEP * 6;
        addSlider(leftX, r3, colW, 45, "autofish.config.valid_range.tooltip",
                () -> Math.max(0, Math.min(45, (int) Math.round(config.validRange * 10.0) - 5)),
                step -> config.validRange = (5 + step) / 10.0,
                step -> Component.translatable("autofish.config.valid_range",
                        String.format(Locale.ROOT, "%.1f", (5 + step) / 10.0)));

        addSlider(rightX, twoCol ? r3 : y + ROW_STEP * 7, colW, 20, "autofish.config.catch_delay.tooltip",
                () -> Math.max(0, Math.min(20, config.catchDelayTicks)),
                step -> config.catchDelayTicks = step,
                step -> Component.translatable("autofish.config.catch_delay",
                        step == 0
                                ? Component.translatable("autofish.config.catch_delay.instant")
                                : Component.literal(String.format(Locale.ROOT, "%.2fs", step * 0.05))));

        int r4 = twoCol ? y + ROW_STEP * 4 : y + ROW_STEP * 8;
        int wideW = twoCol ? (COL_W * 2 + COL_GAP) : colW;
        addSlider(leftX, r4, wideW, 99, "autofish.config.retry_delay.tooltip",
                () -> Math.max(0, Math.min(99, (config.retryDelayTicks - 2) / 2)),
                step -> config.retryDelayTicks = 2 + step * 2,
                step -> Component.translatable("autofish.config.retry_delay",
                        String.format(Locale.ROOT, "%.1f", (2 + step * 2) * 0.05)));

        int doneW = Math.min(220, wideW);
        // [auto-storage] sakelar penyimpanan PV dan pembuangan kelebihan ikan
        int r5 = r4 + ROW_STEP;
        addToggle(leftX, r5, colW, "autofish.config.auto_storage", "autofish.config.auto_storage.tooltip",
                config.autoStorage, v -> config.autoStorage = v);
        addToggle(rightX, twoCol ? r5 : r5 + ROW_STEP, colW, "autofish.config.dispose_excess", "autofish.config.dispose_excess.tooltip",
                config.disposeExcessFish, v -> config.disposeExcessFish = v);
        int doneY = (twoCol ? r5 : r5 + ROW_STEP) + ROW_STEP + 4;
        this.addRenderableWidget(
                Button.builder(CommonComponents.GUI_DONE, button -> this.onClose())
                        .bounds((this.width - doneW) / 2, doneY, doneW, ROW_H)
                        .build()
        );
    }

    private void addToggle(
            int x,
            int y,
            int w,
            String key,
            String tooltipKey,
            boolean initial,
            java.util.function.Consumer<Boolean> setter
    ) {
        this.addRenderableWidget(
                CycleButton.onOffBuilder(initial)
                        .withTooltip(value -> Tooltip.create(Component.translatable(tooltipKey)))
                        .create(x, y, w, ROW_H, Component.translatable(key), (button, value) -> {
                            setter.accept(value);
                            config.saveDefault();
                        })
        );
    }

    private void addSlider(
            int x,
            int y,
            int w,
            int maxStep,
            String tooltipKey,
            IntSupplier initialStep,
            IntConsumer applyStep,
            IntFunction<Component> labelFn
    ) {
        StepSlider slider = new StepSlider(x, y, w, ROW_H, maxStep, config, initialStep, applyStep, labelFn);
        slider.setTooltip(Tooltip.create(Component.translatable(tooltipKey)));
        this.addRenderableWidget(slider);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tickDelta) {
        super.extractRenderState(graphics, mouseX, mouseY, tickDelta);
        graphics.centeredText(this.font, this.title, this.width / 2, 12, 0xFFFFFFFF);
        graphics.centeredText(
                this.font,
                Component.translatable("autofish.config.hint"),
                this.width / 2,
                this.height - 18,
                0xFFAAB4C4
        );
    }

    @Override
    public void onClose() {
        config.saveDefault();
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(this.parent);
        }
    }

    private static final class StepSlider extends AbstractSliderButton {
        private final int maxStep;
        private final AutoFishConfig config;
        private final IntConsumer applyStep;
        private final IntFunction<Component> labelFn;

        StepSlider(
                int x,
                int y,
                int w,
                int h,
                int maxStep,
                AutoFishConfig config,
                IntSupplier initialStep,
                IntConsumer applyStep,
                IntFunction<Component> labelFn
        ) {
            super(x, y, w, h, CommonComponents.EMPTY,
                    maxStep <= 0 ? 0.0 : (double) Math.max(0, Math.min(maxStep, initialStep.getAsInt())) / maxStep);
            this.maxStep = Math.max(1, maxStep);
            this.config = config;
            this.applyStep = applyStep;
            this.labelFn = labelFn;
            updateMessage();
        }

        private int currentStep() {
            return Math.max(0, Math.min(maxStep, (int) Math.round(this.value * maxStep)));
        }

        @Override
        protected void updateMessage() {
            this.setMessage(labelFn.apply(currentStep()));
        }

        @Override
        protected void applyValue() {
            applyStep.accept(currentStep());
            config.saveDefault();
        }
    }
}
