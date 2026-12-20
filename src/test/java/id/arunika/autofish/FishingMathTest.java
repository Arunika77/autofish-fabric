package id.arunika.autofish;

import id.arunika.autofish.FishingMath.BobberEstimate;
import id.arunika.autofish.FishingMath.NearbyPlayer;
import id.arunika.autofish.FishingMath.OtherBobber;
import id.arunika.autofish.FishingMath.SoundOwner;
import id.arunika.autofish.FishingMath.Vec3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FishingMathTest {

    @Test
    void castVelocityMatchesFacingAxesAndPitch() {
        Vec3d forwardZ = FishingMath.castInitialVelocity(0.0f, 0.0f);
        assertTrue(forwardZ.z() > 0.9);
        assertTrue(Math.abs(forwardZ.x()) < 1e-6);
        assertTrue(Math.abs(forwardZ.y()) < 1e-6);

        Vec3d forwardX = FishingMath.castInitialVelocity(-90.0f, 0.0f);
        assertTrue(forwardX.x() > 0.9);
        assertTrue(Math.abs(forwardX.z()) < 1e-6);

        Vec3d lookDown = FishingMath.castInitialVelocity(0.0f, 30.0f);
        assertTrue(lookDown.y() < -0.2);

        Vec3d lookUp = FishingMath.castInitialVelocity(0.0f, -30.0f);
        assertTrue(lookUp.y() > 0.2);
    }

    @Test
    void splashFilterRejectsOtherPlayerBobberNearby() {
        BobberEstimate mine = new BobberEstimate(new Vec3d(10.0, 64.9, 10.0), true, 0, 200);
        List<OtherBobber> others = List.of(
                new OtherBobber(99, new Vec3d(12.3, 64.9, 10.0), 200)
        );
        Vec3d playerPos = new Vec3d(4.0, 65.0, 10.0);

        assertTrue(FishingMath.isSplashForLocal(
                new Vec3d(10.125, 64.875, 10.125), playerPos, mine, others, true));
        assertFalse(FishingMath.isSplashForLocal(
                new Vec3d(12.25, 64.875, 10.0), playerPos, mine, others, true));

        List<OtherBobber> closeOther = List.of(
                new OtherBobber(99, new Vec3d(11.2, 64.9, 10.0), 200)
        );
        assertFalse(FishingMath.isSplashForLocal(
                new Vec3d(11.1, 64.9, 10.0), playerPos, mine, closeOther, true));
    }

    @Test
    void crowdedWithoutTrackedCastWaitsForThrow() {
        assertFalse(FishingMath.isSplashForLocal(
                new Vec3d(5.0, 64.9, 5.0), new Vec3d(0.0, 65.0, 0.0), null, List.of(), true));
        assertTrue(FishingMath.isSplashForLocal(
                new Vec3d(5.0, 64.9, 5.0), new Vec3d(0.0, 65.0, 0.0), null, List.of(), false));
    }

    @Test
    void throwSoundAttachesToNearestPlayer() {
        Vec3d localCenter = new Vec3d(0.0, 65.9, 0.0);
        List<NearbyPlayer> others = List.of(new NearbyPlayer(
                77, new Vec3d(5.0, 65.9, 0.0), new Vec3d(5.0, 66.62, 0.0), 180.0f, 20.0f, true));

        assertInstanceOf(SoundOwner.Local.class,
                FishingMath.classifySoundOwner(new Vec3d(0.1, 65.2, 0.0), localCenter, 0, others));

        SoundOwner res = FishingMath.classifySoundOwner(new Vec3d(4.8, 65.2, 0.0), localCenter, 5, others);
        SoundOwner.Other otherOwner = assertInstanceOf(SoundOwner.Other.class, res);
        assertEquals(77, otherOwner.player().id());
    }

    @Test
    void staleBobberDetectionRequiresWaterAndTimeout() {
        BobberEstimate fresh = new BobberEstimate(
                new Vec3d(0.0, 64.9, 0.0), true, FishingMath.STALE_BOBBER_TIMEOUT_TICKS - 1, 200);
        assertFalse(FishingMath.isBobberStale(fresh));

        BobberEstimate expired = new BobberEstimate(
                new Vec3d(0.0, 64.9, 0.0), true, FishingMath.STALE_BOBBER_TIMEOUT_TICKS, 200);
        assertTrue(FishingMath.isBobberStale(expired));

        BobberEstimate onLand = new BobberEstimate(
                new Vec3d(0.0, 64.9, 0.0), false, FishingMath.STALE_BOBBER_TIMEOUT_TICKS + 100, 200);
        assertFalse(FishingMath.isBobberStale(onLand));

        BobberEstimate customPending = new BobberEstimate(new Vec3d(0.0, 64.9, 0.0), true, 179 * 20, 4000);
        assertFalse(FishingMath.isBobberStale(customPending, 180 * 20));
        BobberEstimate customExpired = new BobberEstimate(new Vec3d(0.0, 64.9, 0.0), true, 180 * 20, 4000);
        assertTrue(FishingMath.isBobberStale(customExpired, 180 * 20));
    }

    @Test
    void configurableValidRangeAndClearLagMessageDetection() {
        BobberEstimate mine = new BobberEstimate(new Vec3d(10.0, 64.9, 10.0), true, 0, 200);
        Vec3d playerPos = new Vec3d(4.0, 65.0, 10.0);

        // 2.2 blocks away: accepted with validRange=2.5, rejected with tight validRange=1.5
        Vec3d splash = new Vec3d(12.2, 64.9, 10.0);
        assertTrue(FishingMath.isSplashForLocal(splash, playerPos, mine, List.of(), false, 2.5));
        assertFalse(FishingMath.isSplashForLocal(splash, playerPos, mine, List.of(), false, 1.5));

        assertTrue(FishingMath.isEntityClearMessage("[HamaUniverse] Cleared 144 entities successfully."));
        assertTrue(FishingMath.isEntityClearMessage("[ClearLag] Removed 35 entities in world."));
        assertFalse(FishingMath.isEntityClearMessage("Entities will be cleared in 30 seconds!"));
        assertFalse(FishingMath.isEntityClearMessage("Hello world"));
    }
}
