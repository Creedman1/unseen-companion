package com.unseencompanion;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;

public final class Geo {
    private Geo() {}

    private static final String[] COMPASS = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};

    public static String compass(int dx, int dz) {
        if (dx == 0 && dz == 0) return "here";
        double deg = Math.toDegrees(Math.atan2(dx, -dz)); // 0 = north (-Z), 90 = east (+X)
        int idx = (int) Math.round(((deg % 360) + 360) % 360 / 45.0) % 8;
        return COMPASS[idx];
    }

    public static int horizontalDistance(BlockPos a, BlockPos b) {
        double dx = b.getX() - a.getX(), dz = b.getZ() - a.getZ();
        return (int) Math.round(Math.sqrt(dx * dx + dz * dz));
    }

    public static double distSq(BlockPos a, int x, int y, int z) {
        double dx = x - a.getX(), dy = y - a.getY(), dz = z - a.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    /** "23 blocks north-east, 4 blocks down". */
    public static String relative(BlockPos from, BlockPos to) {
        int dx = to.getX() - from.getX(), dy = to.getY() - from.getY(), dz = to.getZ() - from.getZ();
        int h = (int) Math.round(Math.sqrt((double) dx * dx + (double) dz * dz));
        StringBuilder sb = new StringBuilder();
        if (h == 0) sb.append("directly ");
        else sb.append(h).append(h == 1 ? " block " : " blocks ").append(compass(dx, dz));
        if (dy > 1) sb.append(h == 0 ? "" : ", ").append(dy).append(" up");
        else if (dy < -1) sb.append(h == 0 ? "" : ", ").append(-dy).append(" down");
        else if (h == 0) sb.append("here");
        return sb.toString();
    }

    /** Where the target is relative to the way the player is facing. yRot is Minecraft yaw (0 = south, 90 = west). */
    public static String bodyRelative(float playerYRot, BlockPos from, BlockPos to) {
        int dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        if (dx == 0 && dz == 0) return "right where you are";
        float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float rel = Mth.wrapDegrees(targetYaw - playerYRot); // positive = to the right
        float a = Math.abs(rel);
        if (a <= 25) return "straight ahead";
        if (a >= 155) return "behind you";
        String side = rel > 0 ? "right" : "left";
        if (a < 70) return "ahead to your " + side;
        if (a <= 110) return "to your " + side;
        return "behind you to the " + side;
    }

    public static String pos(BlockPos p) {
        return "(" + p.getX() + ", " + p.getY() + ", " + p.getZ() + ")";
    }

    public static String pos(int x, int y, int z) {
        return "(" + x + ", " + y + ", " + z + ")";
    }
}
