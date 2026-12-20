package id.arunika.autofish;

import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Pure math and spatial ownership heuristics for separating local fishing bobbers
 * and splash sounds from other players in crowded pools.
 */
public final class FishingMath {
    public static final double LOCAL_THROW_DIST_SQ = 2.5 * 2.5;
    public static final double OTHER_THROW_DIST_SQ = 3.5 * 3.5;
    public static final double SOLO_SPLASH_DIST_SQ = 3.5 * 3.5;
    public static final double CROWDED_SPLASH_DIST_SQ = 1.65 * 1.65;
    public static final double SOLO_UNTRACKED_DIST_SQ = 18.0 * 18.0;
    public static final double LEARN_OTHER_MIN_DIST_SQ = 2.2 * 2.2;
    public static final int STALE_BOBBER_TIMEOUT_TICKS = 20 * 45;
    public static final int MAX_OTHER_BOBBERS = 16;

    private static final Pattern ENTITY_CLEAR_MESSAGE = Pattern.compile(
            "(?i)\\b(?:cleared|removed|purged)\\s+\\d+\\s+entit(?:y|ies)\\b"
    );

    private FishingMath() {
    }

    public record Vec3d(double x, double y, double z) {
    }

    public record BobberEstimate(Vec3d pos, boolean inWater, int ageTicks, int ttl) {
        public BobberEstimate withAgeAndTtl(int newAge, int newTtl) {
            return new BobberEstimate(pos, inWater, newAge, newTtl);
        }
    }

    public record OtherBobber(Integer ownerId, Vec3d pos, int ttl) {
        public OtherBobber withTtl(int newTtl) {
            return new OtherBobber(ownerId, pos, newTtl);
        }
    }

    public record NearbyPlayer(int id, Vec3d center, Vec3d eye, float yaw, float pitch, boolean holdingRod) {
    }

    public sealed interface SoundOwner permits SoundOwner.Local, SoundOwner.Other, SoundOwner.Unknown {
        record Local() implements SoundOwner {
        }

        record Other(NearbyPlayer player) implements SoundOwner {
        }

        record Unknown() implements SoundOwner {
        }
    }

    public static double distSq(Vec3d a, Vec3d b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }

    public static Vec3d playerCenter(Vec3d pos) {
        return new Vec3d(pos.x(), pos.y() + 0.9, pos.z());
    }

    /**
     * Computes vanilla {@code FishingHook} mean initial velocity from degrees {@code [yaw, pitch]}.
     */
    public static Vec3d castInitialVelocity(float yawDeg, float pitchDeg) {
        double ya = -yawDeg * (Math.PI / 180.0) - Math.PI;
        double pa = -pitchDeg * (Math.PI / 180.0);
        double ySin = Math.sin(ya);
        double yCos = Math.cos(ya);
        double xCos = -Math.cos(pa);
        double xSin = Math.sin(pa);

        double dirY;
        if (Math.abs(xCos) < 1e-6) {
            dirY = ((xSin >= 0.0) == (xCos >= 0.0)) ? -5.0 : 5.0;
        } else {
            dirY = Math.max(-5.0, Math.min(5.0, -(xSin / xCos)));
        }

        double vx = -ySin;
        double vy = dirY;
        double vz = -yCos;
        double len = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (len <= 1e-9 || !Double.isFinite(len)) {
            return new Vec3d(0.0, 0.0, 0.0);
        }
        double scale = 0.6 / len + 0.5;
        return new Vec3d(vx * scale, vy * scale, vz * scale);
    }

    public static SoundOwner classifySoundOwner(
            Vec3d soundPos,
            Vec3d localCenter,
            int selfClickTicks,
            List<NearbyPlayer> others
    ) {
        double d2Local = distSq(soundPos, localCenter);

        double bestOtherD2 = Double.POSITIVE_INFINITY;
        NearbyPlayer bestOther = null;
        if (others != null) {
            for (NearbyPlayer p : others) {
                double d2 = distSq(soundPos, p.center());
                if (d2 < bestOtherD2) {
                    bestOtherD2 = d2;
                    bestOther = p;
                }
            }
        }

        if (d2Local <= LOCAL_THROW_DIST_SQ) {
            if (bestOther != null
                    && bestOtherD2 < d2Local
                    && !(selfClickTicks > 0 && d2Local <= 1.8 * 1.8)) {
                return new SoundOwner.Other(bestOther);
            }
            return new SoundOwner.Local();
        }

        if (bestOther != null && bestOtherD2 <= OTHER_THROW_DIST_SQ) {
            return new SoundOwner.Other(bestOther);
        }
        return new SoundOwner.Unknown();
    }

    public static void upsertOtherBobber(List<OtherBobber> bobbers, OtherBobber entry) {
        if (entry.ownerId() != null) {
            for (int i = 0; i < bobbers.size(); i++) {
                if (entry.ownerId().equals(bobbers.get(i).ownerId())) {
                    bobbers.set(i, entry);
                    return;
                }
            }
        }
        for (int i = 0; i < bobbers.size(); i++) {
            OtherBobber existing = bobbers.get(i);
            if (existing.ownerId() == null && distSq(existing.pos(), entry.pos()) <= 0.75 * 0.75) {
                bobbers.set(i, entry);
                return;
            }
        }
        if (bobbers.size() >= MAX_OTHER_BOBBERS) {
            int minIdx = -1;
            int minTtl = Integer.MAX_VALUE;
            for (int i = 0; i < bobbers.size(); i++) {
                if (bobbers.get(i).ttl() < minTtl) {
                    minTtl = bobbers.get(i).ttl();
                    minIdx = i;
                }
            }
            if (minIdx >= 0) {
                bobbers.remove(minIdx);
            }
        }
        bobbers.add(entry);
    }

    public static boolean isSplashForLocal(
            Vec3d splashPos,
            Vec3d playerPos,
            BobberEstimate myBobber,
            List<OtherBobber> otherBobbers,
            boolean crowded
    ) {
        double defaultRange = Math.sqrt(crowded ? CROWDED_SPLASH_DIST_SQ : SOLO_SPLASH_DIST_SQ);
        return isSplashForLocal(splashPos, playerPos, myBobber, otherBobbers, crowded, defaultRange);
    }

    public static boolean isSplashForLocal(
            Vec3d splashPos,
            Vec3d playerPos,
            BobberEstimate myBobber,
            List<OtherBobber> otherBobbers,
            boolean crowded,
            double validRangeBlocks
    ) {
        Double nearestOtherD2 = null;
        if (otherBobbers != null && !otherBobbers.isEmpty()) {
            nearestOtherD2 = otherBobbers.stream()
                    .map(b -> distSq(splashPos, b.pos()))
                    .min(Comparator.naturalOrder())
                    .orElse(null);
        }

        if (myBobber != null) {
            double safeRange = Double.isFinite(validRangeBlocks) ? Math.max(0.5, validRangeBlocks) : 2.5;
            double d2Mine = distSq(splashPos, myBobber.pos());
            double maxD2 = safeRange * safeRange;
            if (d2Mine > maxD2) {
                return false;
            }
            return nearestOtherD2 == null || nearestOtherD2 >= d2Mine;
        }

        if (crowded) {
            return false;
        }
        return distSq(splashPos, playerPos) <= SOLO_UNTRACKED_DIST_SQ;
    }

    public static boolean isBobberStale(BobberEstimate mine) {
        return isBobberStale(mine, STALE_BOBBER_TIMEOUT_TICKS);
    }

    public static boolean isBobberStale(BobberEstimate mine, int timeoutTicks) {
        return mine != null && mine.inWater() && mine.ageTicks() >= Math.max(20, timeoutTicks);
    }

    /**
     * Detects server entity-clear system broadcasts (e.g. ClearLag
     * {@code "[HamaUniverse] Cleared 144 entities successfully."}) that remove active fishing bobbers.
     */
    public static boolean isEntityClearMessage(String plainMessage) {
        if (plainMessage == null || plainMessage.isBlank()) {
            return false;
        }
        return ENTITY_CLEAR_MESSAGE.matcher(plainMessage).find();
    }
}
