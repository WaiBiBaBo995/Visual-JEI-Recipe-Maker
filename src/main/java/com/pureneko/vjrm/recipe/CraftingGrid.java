package com.pureneko.vjrm.recipe;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.pureneko.vjrm.recipe.RecipeDocument.Field;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The nine editor cells, before the vanilla serializer trims borders or a viewer centers inputs. */
public final class CraftingGrid {
    public static final String SHAPED = "minecraft:crafting_shaped";
    public static final String SHAPELESS = "minecraft:crafting_shapeless";
    private final Field[] inputs = new Field[9];

    // Shapeless JSON has no empty slots. Only the editor keeps these array-index-to-cell positions.
    public CraftingGrid(JsonObject json, List<Integer> positions) {
        String type = json.get("type").getAsString();
        if (SHAPED.equals(type)) {
            char[] symbols = symbols(json);
            for (int i = 0; i < 9; i++) {
                if (symbols[i] != ' ') inputs[i] = field("key", String.valueOf(symbols[i]));
            }
        } else if (SHAPELESS.equals(type)) {
            int size = json.getAsJsonArray("ingredients").size();
            for (int i = 0; i < size; i++) {
                int cell = positions.size() == size ? positions.get(i) : i;
                inputs[cell] = field("ingredients", Integer.toString(i));
            }
        } else throw new IllegalArgumentException("vjrm.error.ingredient");
    }

    private static Field field(String name, String part) {
        return new Field(List.of(name, part), false, false);
    }

    public Field input(int cell) {
        return inputs[cell] == null ? field("$crafting", Integer.toString(cell)) : inputs[cell];
    }

    public List<Integer> positions() {
        var result = new ArrayList<Integer>();
        for (int i = 0; i < 9; i++) if (inputs[i] != null) result.add(i);
        return result;
    }

    /** Keep surviving inputs in place when the raw JSON editor inserts or removes array entries. */
    public static List<Integer> remap(JsonArray before, JsonArray after, List<Integer> positions) {
        if (before.size() != positions.size() || after.size() > 9) return List.of();
        if (before.size() == after.size()) return List.copyOf(positions);
        var cells = new ArrayList<Integer>();
        for (var ingredient : after) {
            int cell = -1;
            for (int i = 0; i < before.size(); i++) {
                if (!cells.contains(positions.get(i)) && ingredient.equals(before.get(i))) {
                    cell = positions.get(i);
                    break;
                }
            }
            cells.add(cell);
        }
        for (int i = 0; i < cells.size(); i++) if (cells.get(i) < 0) {
            int cell = i < positions.size() ? positions.get(i) : 0;
            if (cells.contains(cell)) cell = 0;
            while (cells.contains(cell)) cell++;
            cells.set(i, cell);
        }
        return cells;
    }

    /** Convert the original predicates, including alternatives, tags and components. */
    public JsonObject switched(RecipeDocument document) {
        var json = document.json();
        if (SHAPED.equals(document.type())) {
            var ingredients = new JsonArray();
            for (var input : inputs) if (input != null) ingredients.add(document.get(input).deepCopy());
            json.remove("key");
            json.remove("pattern");
            json.add("ingredients", ingredients);
            json.addProperty("type", SHAPELESS);
        } else {
            var keys = new JsonObject();
            char[] symbols = "         ".toCharArray();
            for (int i = 0; i < 9; i++) if (inputs[i] != null) {
                symbols[i] = (char) ('A' + i);
                keys.add(String.valueOf(symbols[i]), document.get(inputs[i]).deepCopy());
            }
            json.remove("ingredients");
            json.add("key", keys);
            json.add("pattern", rows(symbols));
            json.addProperty("type", SHAPED);
        }
        return json;
    }

    private static char[] symbols(JsonObject json) {
        char[] result = new char[9];
        Arrays.fill(result, ' ');
        JsonArray rows = json.getAsJsonArray("pattern");
        for (int y = 0; y < rows.size(); y++) {
            String row = rows.get(y).getAsString();
            if (y >= 3 || row.length() > 3) throw new IllegalArgumentException("vjrm.error.required");
            row.getChars(0, row.length(), result, y * 3);
        }
        return result;
    }

    private static JsonArray rows(char[] symbols) {
        JsonArray rows = new JsonArray();
        for (int i = 0; i < 9; i += 3) rows.add(new String(symbols, i, 3));
        return rows;
    }

    static Field insert(JsonObject json, int cell, JsonElement ingredient) {
        if (cell < 0 || cell >= 9) throw new IllegalArgumentException("vjrm.error.required");
        if (SHAPELESS.equals(json.get("type").getAsString())) {
            var inputs = json.getAsJsonArray("ingredients");
            if (inputs.size() >= 9) throw new IllegalArgumentException("vjrm.error.required");
            inputs.add(ingredient);
            return field("ingredients", Integer.toString(inputs.size() - 1));
        }
        var symbols = symbols(json);
        if (symbols[cell] != ' ') throw new IllegalArgumentException("vjrm.error.required");
        return putSymbol(json, cell, symbols, ingredient);
    }

    /** Split a shared key only when one of its cells is edited. Opening a recipe is lossless. */
    static Field isolate(JsonObject json, int cell, Field input) {
        if (cell < 0 || !SHAPED.equals(json.get("type").getAsString()) ||
                !input.path().getFirst().equals("key")) return input;
        char[] symbols = symbols(json);
        String key = String.valueOf(symbols[cell]);
        if (!input.path().equals(List.of("key", key))) return input;
        for (int i = 0; i < 9; i++) {
            if (i != cell && symbols[i] == symbols[cell]) {
                return putSymbol(json, cell, symbols, json.getAsJsonObject("key").get(key).deepCopy());
            }
        }
        return input;
    }

    private static Field putSymbol(JsonObject json, int cell, char[] symbols, JsonElement ingredient) {
        JsonObject keys = json.getAsJsonObject("key");
        char symbol = 'A';
        while (keys.has(String.valueOf(symbol))) symbol++;
        symbols[cell] = symbol;
        keys.add(String.valueOf(symbol), ingredient);
        json.add("pattern", rows(symbols));
        return field("key", String.valueOf(symbol));
    }
}
