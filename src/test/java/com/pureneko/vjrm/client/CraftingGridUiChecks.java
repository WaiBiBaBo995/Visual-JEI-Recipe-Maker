package com.pureneko.vjrm.client;

import com.mojang.blaze3d.platform.InputConstants;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.pureneko.vjrm.recipe.RecipeDocument;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static com.pureneko.vjrm.client.EditorFeatureChecks.check;
import static com.pureneko.vjrm.client.EditorFeatureChecks.field;

/** Check physical grid positions independently of JEI slot ordering. */
final class CraftingGridUiChecks {
    private static final String ID = "vjrm:grid_test";

    private static List<RecipePreview.Slot> inputs(RecipeEditorScreen editor) throws Exception {
        var layout = (RecipePreview.Layout) field(editor, "layout");
        check(layout != null, "Missing crafting preview");
        var slots = layout.getRecipeSlotsView().getSlotViews().stream()
                .filter(slot -> slot.getRole() == RecipePreview.Role.INPUT)
                .sorted(Comparator.comparingInt((RecipePreview.Slot s) -> s.getRect().getY())
                        .thenComparingInt(s -> s.getRect().getX())).toList();
        check(slots.size() == 9, "Crafting preview must expose all nine cells");
        return slots;
    }

    private static void expect(RecipeEditorScreen editor, Map<Integer, Item> expected) throws Exception {
        for (int i = 0; i < 40; i++) editor.tick();
        var slots = inputs(editor);
        for (int i = 0; i < 9; i++) {
            var value = slots.get(i).getDisplayedIngredient().map(RecipePreview.Value::getIngredient).orElse(null);
            Item item = expected.get(i);
            check(item == null ? value == null : value instanceof ItemStack stack && stack.is(item),
                    "Crafting cell " + i + " expected " + item + ", got " + value);
        }
    }

    // Aim at the visible slot itself, without using the editor's field-to-drop-target mapping.
    private static void edit(RecipeEditorScreen editor, int cell, Item replacement) throws Exception {
        var rect = inputs(editor).get(cell).getRect();
        float scale = (float) field(editor, "uiScale");
        float preview = (float) field(editor, "previewScale");
        double x = ((int) field(editor, "previewX") + (rect.getX() + rect.getWidth() / 2.) * preview) * scale;
        double y = ((int) field(editor, "previewY") + (rect.getY() + rect.getHeight() / 2.) * preview) * scale;
        if (replacement == null) {
            check(editor.mouseClicked(x, y, InputConstants.MOUSE_BUTTON_RIGHT), "Right-click missed crafting cell " + cell);
            editor.mouseReleased(x, y, InputConstants.MOUSE_BUTTON_RIGHT);
            return;
        }
        Minecraft.getInstance().player.getInventory().setItem(0, new ItemStack(replacement));
        var inventoryRect = RecipeEditorScreen.class.getDeclaredMethod("inventoryRect", int.class);
        inventoryRect.setAccessible(true);
        var start = (Rect2i) inventoryRect.invoke(editor, 0);
        double sx = (start.getX() + 9) * scale, sy = (start.getY() + 9) * scale;
        editor.mouseClicked(sx, sy, InputConstants.MOUSE_BUTTON_LEFT);
        editor.mouseDragged(x, y, InputConstants.MOUSE_BUTTON_LEFT, x - sx, y - sy);
        editor.mouseReleased(x, y, InputConstants.MOUSE_BUTTON_LEFT);
    }

    private static JsonObject toggle(RecipeEditorScreen editor, String expectedType, JsonObject original) throws Exception {
        var button = (Button) field(editor, "craftingButton");
        check(button != null && button.visible && button.active, "Missing crafting mode control");
        var layout = (RecipePreview.Layout) field(editor, "layout");
        check((int) field(editor, "previewX") + layout.getRect().getWidth() * (float) field(editor, "previewScale")
                <= button.getX() && button.getX() + button.getWidth() <= editor.panelX() + editor.panelWidth(),
                "Crafting button must fit to the right of the preview");
        var label = button.getMessage().getString();
        float scale = (float) field(editor, "uiScale");
        double x = (button.getX() + button.getWidth() / 2.) * scale;
        double y = (button.getY() + button.getHeight() / 2.) * scale;
        check(editor.mouseClicked(x, y, InputConstants.MOUSE_BUTTON_LEFT), "Crafting button click missed");
        editor.mouseReleased(x, y, InputConstants.MOUSE_BUTTON_LEFT);
        check(!label.equals(((Button) field(editor, "craftingButton")).getMessage().getString()), "Stale mode label");
        var doc = (RecipeDocument) field(editor, "document");
        check(doc.type().equals("minecraft:crafting_" + expectedType), "Wrong mode after toggle");
        check(ID.equals(field(editor, "recipeId")), "Toggle changed the recipe ID");
        var json = doc.json();
        for (String key : List.of("result", "group", "category", "custom_extension"))
            check(original.get(key).equals(json.get(key)), "Toggle changed " + key);
        doc.decode(Minecraft.getInstance().level.registryAccess());
        return json;
    }

    private static void applyAfterResize(RecipeEditorScreen editor) throws Exception {
        var slot = inputs(editor).get(8);
        var area = editor.dropTargets(new ItemStack(Items.STONE)).stream()
                .filter(t -> t.slot() == slot).findFirst().orElseThrow().area();
        editor.mouseClicked(area.getX() + 2, area.getY() + 2, InputConstants.MOUSE_BUTTON_LEFT);
        editor.mouseReleased(area.getX() + 2, area.getY() + 2, InputConstants.MOUSE_BUTTON_LEFT);
        editor.init(Minecraft.getInstance(), 427, 240);
        var apply = editor.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.getMessage().equals(Component.translatable("vjrm.apply"))).findFirst().orElseThrow();
        apply.onPress(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_RETURN,InputConstants.KEYCODE_RETURN,0));
        ((EditBox) field(editor, "valueBox")).setValue("minecraft:iron_ingot");
        apply.onPress(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_RETURN,InputConstants.KEYCODE_RETURN,0));
        expect(editor, Map.of(0, Items.STONE, 4, Items.STONE, 8, Items.IRON_INGOT));
    }

    static void run() throws Exception {
        var mc = Minecraft.getInstance();
        var previous = mc.gui.screen();
        var saved = mc.player.getInventory().getItem(0).copy();
        try {
            var furnace = new RecipeEditorScreen(RecipeDocument.template("smelting"), null, ID, null);
            mc.gui.setScreen(furnace);
            var hidden = (Button) field(furnace, "craftingButton");
            check(hidden == null || !hidden.visible, "Crafting button visible on a furnace");
            var recipe = JsonParser.parseString("""
                    {"type":"minecraft:crafting_shaped","pattern":["A  "," A ","  A"],
                     "key":{"A":"minecraft:stone"},"result":{"id":"minecraft:diamond","count":3},
                     "group":"grid_test","category":"misc","custom_extension":42}
                    """).getAsJsonObject();
            var editor = new RecipeEditorScreen(new RecipeDocument(recipe), null, ID, null);
            mc.gui.setScreen(editor);
            applyAfterResize(editor);
            editor = new RecipeEditorScreen(new RecipeDocument(recipe), null, ID, null);
            mc.gui.setScreen(editor);
            edit(editor, 4, Items.EMERALD);
            expect(editor, Map.of(0, Items.STONE, 4, Items.EMERALD, 8, Items.STONE));
            edit(editor, 8, null);
            expect(editor, Map.of(0, Items.STONE, 4, Items.EMERALD));
            edit(editor, 4, null);
            expect(editor, Map.of(0, Items.STONE));
            edit(editor, 8, Items.STONE);
            var corners = Map.of(0, Items.STONE, 8, Items.STONE);
            expect(editor, corners);
            var shapeless = toggle(editor, "shapeless", recipe);
            check(shapeless.getAsJsonArray("ingredients").size() == 2, "Toggle merged repeated inputs");
            expect(editor, corners);
            var reopened = new RecipeEditorScreen(new RecipeDocument(shapeless), null, ID, null);
            mc.gui.setScreen(reopened);
            expect(reopened, Map.of(0, Items.STONE, 1, Items.STONE));
            mc.gui.setScreen(editor);
            expect(editor, corners);
            edit(editor, 4, Items.EMERALD);
            expect(editor, Map.of(0, Items.STONE, 4, Items.EMERALD, 8, Items.STONE));
            edit(editor, 4, null);
            expect(editor, corners);
            edit(editor, 0, null);
            expect(editor, Map.of(8, Items.STONE));
            toggle(editor, "shaped", recipe);
            expect(editor, Map.of(8, Items.STONE));
            edit(editor, 0, Items.GOLD_INGOT);
            edit(editor, 8, null);
            expect(editor, Map.of(0, Items.GOLD_INGOT));
            System.out.println("PASS crafting grid: mode switch, shared keys, fixed drop and removal positions after ticks");
        } finally {
            mc.player.getInventory().setItem(0, saved);
            mc.gui.setScreen(previous);
        }
    }
}
