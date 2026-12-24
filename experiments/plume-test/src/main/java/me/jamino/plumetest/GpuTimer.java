package me.jamino.plumetest;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.GpuQueryPool;

import java.util.OptionalLong;
import java.util.function.LongConsumer;

/** GPU time between two points of a frame, read back some frames later so that nothing waits for it. */
final class GpuTimer {
    private static final int SLOTS = 12;

    private final GpuQueryPool pool = RenderSystem.getDevice().createTimestampQueryPool(SLOTS * 2);
    private final LongConsumer[] receivers = new LongConsumer[SLOTS];
    private int slot;
    private int lost;

    /** Measurements that were not ready in time. */
    int lost() { return lost; }

    /** Starts a frame's measurement; its nanoseconds go to {@code receiver}. */
    void expect(LongConsumer receiver) {
        slot = (slot + 1) % SLOTS;
        if (receivers[slot] != null) {
            OptionalLong[] values = pool.getValues(slot * 2, 2);
            if (values[0].isPresent() && values[1].isPresent()) {
                long ticks = values[1].getAsLong() - values[0].getAsLong();
                receivers[slot].accept((long) (ticks * (double) RenderSystem.getDevice().getDeviceInfo().timestampPeriod()));
            } else {
                lost++;
            }
        }
        receivers[slot] = receiver;
    }

    void begin(CommandEncoder encoder) {
        encoder.writeTimestamp(pool, slot * 2);
    }

    void end(CommandEncoder encoder) {
        encoder.writeTimestamp(pool, slot * 2 + 1);
    }
}
