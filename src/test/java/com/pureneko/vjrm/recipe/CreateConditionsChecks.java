package com.pureneko.vjrm.recipe;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import static com.pureneko.vjrm.recipe.CreateConditions.*;
import static com.pureneko.vjrm.recipe.CreateConditions.Kind.*;

/** Pure Gson checks, independent of Minecraft and optional mod initialization. */
public final class CreateConditionsChecks {
    public static void main(String[] args) {
        heatConditions();
        booleanConditions();
        assemblySteps();
        invalidSelections();
        System.out.println("PASS Create condition defaults, edits, isolation and validation");
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static JsonObject edit(JsonObject source, String value) {
        var before = source.deepCopy();
        var draft = change(source, read(source).get(0), value);
        check(source.equals(before) && draft != source, "Source mutated or reused");
        return draft;
    }

    private static void heatConditions() {
        for (String type : List.of("create:mixing", "create:compacting")) {
            var recipe = json("""
                {"type":"%s","ingredients":[{"item":"minecraft:stone"}],"extra":{"foo":1}}
                """.formatted(type));
            check(read(recipe).equals(List.of(new Condition(HEAT, -1, "none"))), "Missing heat default");
            check(edit(recipe, "none").equals(recipe), "Re-selecting default added a field");
            var heated = edit(recipe, "heated");
            check(heated.get("heatRequirement").getAsString().equals("heated"), "Incorrect heat key");
            var hot = edit(heated, "superheated");
            check(read(hot).get(0).value().equals("superheated"), "Superheat not applied");
            check(edit(hot, "none").equals(recipe), "Removing heat changed other data");
            recipe.addProperty("heatRequirement", "none");
            check(edit(recipe, "none").equals(recipe), "Explicit none was normalized");
            recipe.addProperty("heatRequirement", "addon:cold");
            check(read(recipe).get(0).value().equals("unknown"), "Unrecognized heat displayed as a known option");
            check(edit(recipe, "heated").equals(heated), "Could not replace an unknown heat value");
        }
    }

    private static void booleanConditions() {
        for (String type : List.of("create:deploying", "create:item_application")) {
            var recipe = new JsonObject();
            recipe.addProperty("type", type);
            check(read(recipe).equals(List.of(new Condition(KEEP, -1, "false"))), "Missing keep default");
            check(edit(recipe, "false").equals(recipe), "Re-selecting false added a field");
            var keep = edit(recipe, "true");
            check(keep.getAsJsonPrimitive("keepHeldItem").isBoolean(), "Keep flag must be a boolean");
            check(read(edit(keep, "false")).get(0).value().equals("false"), "Failed to turn keep off");
        }
        var mechanical = json("""
            {"type":"create:mechanical_crafting","pattern":["AA"]}
            """);
        check(read(mechanical).equals(List.of(new Condition(MIRROR, -1, "true"))), "Wrong mirror default");
        check(edit(mechanical, "true").equals(mechanical), "Re-selecting true added a mirror field");
        var mirrored = edit(edit(mechanical, "false"), "true");
        check(mirrored.getAsJsonPrimitive("acceptMirrored").isBoolean(), "Mirror flag must be a boolean");
        check(!edit(mirrored, "false").get("acceptMirrored").getAsBoolean(), "Mirror flag not cleared");
    }

    private static void assemblySteps() {
        var recipe = json("""
            {"type":"create:sequenced_assembly","loops":5,"sequence":[
              {"type":"create:pressing"},
              {"type":"create:deploying","keepHeldItem":true},
              {"type":"create:filling"},
              {"type":"create:deploying","extra":[42]},
              {"type":"create:deploying","keepHeldItem":"true"},
              {"type":"create:item_application"},
              {"type":"addon:deploying"},null
            ]}
            """);
        var expected = List.of(new Condition(KEEP, 1, "true"), new Condition(KEEP, 3, "false"),
            new Condition(KEEP, 4, "unknown"));
        check(read(recipe).equals(expected), "Wrong sequence step filtering or indices");
        var draft = change(recipe, expected.get(1), "true");
        check(read(recipe).equals(expected), "Edited the source sequence");
        var wanted = recipe.deepCopy();
        wanted.getAsJsonArray("sequence").get(3).getAsJsonObject().addProperty("keepHeldItem", true);
        check(draft.equals(wanted), "Step edit affected unrelated data");
        reject(draft, expected.get(1), "false");
        reject(recipe, new Condition(KEEP, 0, "false"), "true");
        reject(recipe, new Condition(KEEP, 12, "false"), "true");
    }

    private static void invalidSelections() {
        for (String type : List.of("minecraft:crafting_shapeless", "create:automatic_packing", "create:pressing", "addon:mixing")) {
            var recipe = new JsonObject();
            recipe.addProperty("type", type);
            check(read(recipe).isEmpty(), "Unsupported serializer received controls");
            reject(recipe, new Condition(HEAT, -1, "none"), "heated");
        }
        var recipe = new JsonObject();
        recipe.addProperty("type", "create:mixing");
        reject(recipe, read(recipe).get(0), "boiling");
        reject(recipe, new Condition(MIRROR, -1, "false"), "true");
        recipe.addProperty("type", "create:deploying");
        reject(recipe, read(recipe).get(0), "yes");
    }

    private static void reject(JsonObject recipe, Condition condition, String value) {
        var before = recipe.deepCopy();
        try {
            change(recipe, condition, value);
            throw new AssertionError("Accepted invalid option " + condition + " = " + value);
        } catch (IllegalArgumentException expected) {
            check(recipe.equals(before), "Invalid option altered source");
        }
    }
}
