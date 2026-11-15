package com.metabolism.metabolismmod.food;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Owned by the overworld's storage, never by a cross-world static cache. */
final class FoodDatabaseSavedData extends SavedData {
    private static final int FORMAT_VERSION = 1;
    private static final Factory<FoodDatabaseSavedData> FACTORY =
            new Factory<>(FoodDatabaseSavedData::new, FoodDatabaseSavedData::load);
    private Map<ResourceLocation, FoodProfile> profiles = Map.of();
    private List<String> issues = List.of();
    private String buildId = "";
    private String fingerprint = "";
    private int unresolved;
    // Disk cache is diagnostic until this session validates/rebuilds current inputs.
    private boolean ready;

    static FoodDatabaseSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "mlmetabolism_food_database");
    }

    Map<ResourceLocation, FoodProfile> profiles() { return ready ? profiles : Map.of(); }
    List<String> issues() { return issues; }
    int unresolved() { return unresolved; }
    boolean ready() { return ready; }
    String buildId() { return buildId; }

    void publish(Map<ResourceLocation, FoodProfile> newProfiles, List<String> newIssues,
                 String newBuildId, String newFingerprint, int newUnresolved) {
        profiles = Map.copyOf(newProfiles);
        issues = List.copyOf(newIssues);
        buildId = newBuildId;
        fingerprint = newFingerprint;
        unresolved = newUnresolved;
        ready = true;
        setDirty();
    }

    private static FoodDatabaseSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        if (tag.getInt("format_version") != FORMAT_VERSION) {
            throw new IllegalArgumentException("Unsupported food database cache version; rebuild required");
        }
        FoodDatabaseSavedData data = new FoodDatabaseSavedData();
        Map<ResourceLocation, FoodProfile> profiles = new TreeMap<>();
        CompoundTag entries = tag.getCompound("profiles");
        for (String id : entries.getAllKeys()) {
            if (!entries.contains(id, Tag.TAG_COMPOUND)) throw new IllegalArgumentException("Invalid profile " + id);
            profiles.put(ResourceLocation.parse(id), FoodProfile.load(entries.getCompound(id)));
        }
        data.profiles = Map.copyOf(profiles);
        data.issues = FoodProfile.readStrings(tag, "issues");
        data.buildId = tag.getString("build_id");
        data.fingerprint = tag.getString("input_fingerprint");
        data.unresolved = tag.getInt("unresolved_count");
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("format_version", FORMAT_VERSION);
        tag.putInt("algorithm_version", 1);
        tag.putString("build_id", buildId);
        tag.putString("input_fingerprint", fingerprint);
        tag.putInt("unresolved_count", unresolved);
        tag.put("issues", FoodProfile.strings(issues));
        CompoundTag entries = new CompoundTag();
        profiles.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                entries.put(entry.getKey().toString(), entry.getValue().save()));
        tag.put("profiles", entries);
        return tag;
    }
}
