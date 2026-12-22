package com.shinoaki.wowsreplay.shipdata.derived;

/** 360 个舷角（0..359，船头 0、顺时针）上的一个值。对齐 Rust {@code bearing.rs PerBearing}。 */
public final class PerBearing {

    public static final int BEARINGS = 360;

    private final double[] values;

    private PerBearing(double[] values) {
        this.values = values;
    }

    public static PerBearing uniform(double value) {
        double[] v = new double[BEARINGS];
        java.util.Arrays.fill(v, value);
        return new PerBearing(v);
    }

    /** 该 hardpoint 的炮塔在能打到的舷角上取 {@code value}，否则 0（Rust PerBearing::mount）。 */
    public static PerBearing mount(MountCoverage coverage, String hardpoint, double value) {
        double[] v = new double[BEARINGS];
        boolean[] bears = coverage.row(hardpoint);
        if (bears != null) {
            for (int i = 0; i < BEARINGS; i++) if (bears[i]) v[i] = value;
        }
        return new PerBearing(v);
    }

    public static PerBearing fromFn(java.util.function.IntToDoubleFunction fn) {
        double[] v = new double[BEARINGS];
        for (int i = 0; i < BEARINGS; i++) v[i] = fn.applyAsDouble(i);
        return new PerBearing(v);
    }

    public double at(int bearing) {
        return values[Math.floorMod(bearing, BEARINGS)];
    }

    public PerBearing plus(PerBearing other) {
        double[] v = new double[BEARINGS];
        for (int i = 0; i < BEARINGS; i++) v[i] = values[i] + other.values[i];
        return new PerBearing(v);
    }

    public PerBearing max(PerBearing other) {
        double[] v = new double[BEARINGS];
        for (int i = 0; i < BEARINGS; i++) v[i] = Math.max(values[i], other.values[i]);
        return new PerBearing(v);
    }

    /** 最大值所在的舷角；并列时取离正横最近的（再取较小角）——Rust {@code PerBearing::best}。 */
    public int best() {
        int best = 0;
        for (int b = 0; b < BEARINGS; b++) {
            double value = values[b];
            double current = values[best];
            boolean better = value > current || (value == current && offBeam(b) < offBeam(best));
            if (better) best = b;
        }
        return best;
    }

    private static int offBeam(int bearing) {
        return Math.min(Math.abs(bearing - 90), Math.abs(bearing - 270));
    }
}
