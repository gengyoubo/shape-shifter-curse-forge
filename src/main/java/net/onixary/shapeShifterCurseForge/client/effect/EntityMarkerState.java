package net.onixary.shapeShifterCurseForge.client.effect;

import net.onixary.shapeShifterCurseForge.power.DepthPulseService;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Each marker counts client ticks from its own reveal, whatever the frame rate. */
final class EntityMarkerState {
    private final Map<UUID, Timers> targets = new HashMap<>();

    void show(UUID target, int mask, int ticks) {
        targets.computeIfAbsent(target, id -> new Timers()).start(mask, ticks);
    }

    boolean active() {
        return !targets.isEmpty();
    }

    int matches(UUID id, int paletteSlots) {
        Timers timers = targets.get(id);
        return timers == null ? 0 : paletteSlots & timers.mask;
    }

    void tick() {
        targets.values().removeIf(Timers::advance);
    }

    void clear() {
        targets.clear();
    }

    private static final class Timers {
        private final int[] remaining = new int[DepthPulseService.MAX_MARKER_SLOT];
        private int mask;

        void start(int slots, int ticks) {
            mask |= slots;
            for (int bits = slots; bits != 0; bits &= bits - 1) remaining[Integer.numberOfTrailingZeros(bits)] = ticks;
        }

        /** Returns true once every slot has run out. */
        boolean advance() {
            for (int bits = mask; bits != 0; bits &= bits - 1) {
                int slot = Integer.numberOfTrailingZeros(bits);
                if (--remaining[slot] == 0) mask &= ~(1 << slot);
            }
            return mask == 0;
        }
    }
}
