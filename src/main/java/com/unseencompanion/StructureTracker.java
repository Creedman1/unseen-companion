package com.unseencompanion;

import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Learns structure locations as the player walks into them. Never searches unexplored chunks. */
public final class StructureTracker {
    private StructureTracker() {}

    record Found(String id, StructureStart start) {}

    static List<Found> startsAt(ServerLevel level, BlockPos pos) {
        List<Found> out = new ArrayList<>();
        StructureManager sm = level.structureManager();
        Registry<Structure> reg = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        for (Map.Entry<Structure, LongSet> e : sm.getAllStructuresAt(pos).entrySet()) {
            StructureStart start = sm.getStructureAt(pos, e.getKey());
            if (start == null || !start.isValid()) continue;
            ResourceLocation id = reg.getKey(e.getKey());
            out.add(new Found(id == null ? "unknown" : id.toString(), start));
        }
        return out;
    }

    public static List<String> structuresAt(ServerLevel level, BlockPos pos) {
        List<String> ids = new ArrayList<>();
        for (Found f : startsAt(level, pos)) ids.add(f.id());
        return ids;
    }

    /** @return ids of structures recorded for the first time by this scan. */
    public static List<String> scan(CompanionData d, ServerPlayer p) {
        List<String> fresh = new ArrayList<>();
        ServerLevel level = p.serverLevel();
        String dim = level.dimension().location().toString();
        for (Found f : startsAt(level, p.blockPosition())) {
            long key = f.start().getChunkPos().toLong();
            if (d.knowsStructure(f.id(), key)) continue;
            BoundingBox bb = f.start().getBoundingBox();
            BlockPos c = bb.getCenter();
            d.structures.add(new CompanionData.KnownStructure(f.id(), dim, c.getX(), c.getY(), c.getZ(), key, level.getGameTime()));
            d.setDirty();
            fresh.add(f.id() + " near " + Geo.pos(c));
            UnseenCompanion.LOGGER.info("[UnseenCompanion] Recorded structure {} near {} in {}", f.id(), Geo.pos(c), dim);
        }
        return fresh;
    }
}
