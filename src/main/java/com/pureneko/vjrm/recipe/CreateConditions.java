package com.pureneko.vjrm.recipe;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/** Editable Create options are determined by the source serializer, even for proxy displays. */
public final class CreateConditions {
    private CreateConditions() {}

    static final String HEAT_KEY = "heat_requirement";
    static final String KEEP_KEY = "keep_held_item";
    static final String MIRROR_KEY = "accept_mirrored";
    static final String MIRROR_DEFAULT = "unknown"; // Required by the 1.21.1 codec.

    public enum Kind { HEAT, KEEP, MIRROR }
    /** Step is -1 for the recipe itself, otherwise the original index in sequence. */
    public record Condition(Kind kind, int step, String value) {}

    public static List<Condition> read(JsonObject json) {
        return switch (type(json)) {
            case "create:mixing", "create:compacting" ->
                List.of(new Condition(Kind.HEAT, -1, heat(json.get(HEAT_KEY))));
            case "create:deploying", "create:item_application" -> List.of(keep(json, -1));
            case "create:mechanical_crafting" ->
                List.of(new Condition(Kind.MIRROR, -1, bool(json.get(MIRROR_KEY), MIRROR_DEFAULT)));
            case "create:sequenced_assembly" -> sequence(json);
            default -> List.of();
        };
    }

    private static String type(JsonObject json) {
        var type = json.get("type");
        return type != null && type.isJsonPrimitive() && type.getAsJsonPrimitive().isString()
            ? type.getAsString() : "";
    }

    private static List<Condition> sequence(JsonObject json) {
        var sequence = json.get("sequence");
        if (sequence == null || !sequence.isJsonArray()) return List.of();
        var steps = sequence.getAsJsonArray();
        var result = new ArrayList<Condition>();
        for (int i = 0; i < steps.size(); i++) {
            var step = steps.get(i);
            // Of the two item application types, only deploying implements IAssemblyRecipe.
            if (step.isJsonObject() && type(step.getAsJsonObject()).equals("create:deploying")) {
                result.add(keep(step.getAsJsonObject(), i));
            }
        }
        return List.copyOf(result);
    }

    private static Condition keep(JsonObject json, int step) {
        return new Condition(Kind.KEEP, step, bool(json.get(KEEP_KEY), "false"));
    }

    private static String bool(JsonElement value, String defaultValue) {
        if (value == null) return defaultValue;
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
            ? value.getAsString() : "unknown";
    }

    private static boolean validHeat(String value) {
        return "none".equals(value) || "heated".equals(value) || "superheated".equals(value);
    }

    private static String heat(JsonElement value) {
        if (value == null) return "none";
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && validHeat(value.getAsString())
            ? value.getAsString() : "unknown";
    }

    /** Return a separate draft. Reject obsolete selections and never normalize untouched fields. */
    public static JsonObject change(JsonObject json, Condition condition, String value) {
        if (condition == null || !read(json).contains(condition))
            throw new IllegalArgumentException("Invalid or stale Create condition");
        boolean valid = condition.kind() == Kind.HEAT ? validHeat(value) : "true".equals(value) || "false".equals(value);
        if (!valid) throw new IllegalArgumentException("Invalid Create condition value");
        var draft = json.deepCopy();
        if (condition.value().equals(value)) return draft;
        var target = condition.step() < 0 ? draft : draft.getAsJsonArray("sequence").get(condition.step()).getAsJsonObject();
        switch (condition.kind()) {
            case HEAT -> {
                if ("none".equals(value)) target.remove(HEAT_KEY);
                else target.addProperty(HEAT_KEY, value);
            }
            case KEEP -> target.addProperty(KEEP_KEY, Boolean.parseBoolean(value));
            case MIRROR -> target.addProperty(MIRROR_KEY, Boolean.parseBoolean(value));
        }
        return draft;
    }
}
