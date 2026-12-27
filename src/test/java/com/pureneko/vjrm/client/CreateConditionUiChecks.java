package com.pureneko.vjrm.client;

import com.pureneko.vjrm.recipe.CreateConditions;
import com.pureneko.vjrm.recipe.RecipeDocument;
import com.pureneko.vjrm.recipe.RecipeSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;

import java.util.List;

import static com.pureneko.vjrm.client.EditorFeatureChecks.check;
import static com.pureneko.vjrm.client.EditorFeatureChecks.field;

/** Exercise the shared editor with JEI, EMI or JEMI, including scaled mouse coordinates. */
final class CreateConditionUiChecks {
    private static void click(RecipeEditorScreen screen, Button button, int yOffset) throws Exception {
        float scale = (float) field(screen, "uiScale");
        double x = (button.getX() + button.getWidth() / 2.0) * scale;
        double y = (button.getY() + yOffset) * scale;
        check(screen.mouseClicked(x, y, 0), "Condition click missed the control");
        screen.mouseReleased(x, y, 0);
    }

    private static void open(RecipeEditorScreen screen) throws Exception {
        var panel = (CreateConditionPanel) field(screen, "conditions");
        click(screen, (Button) field(panel, "value"), 8);
        check(panel.showing(), "Dropdown did not open");
    }

    static void showExample(RecipeDocument original, String path) throws Exception {
        var editor = new RecipeEditorScreen(new RecipeDocument(original.json()), null, "vjrm:" + path, null);
        Minecraft.getInstance().setScreen(editor);
        var panel = (CreateConditionPanel) field(editor, "conditions");
        if (path.startsWith("sequenced_assembly/")) click(editor, (Button) field(panel, "next"), 8);
        open(editor);
        editor.keyPressed(GLFW.GLFW_KEY_DOWN, 0, 0);
        editor.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0);
        open(editor);
    }

    static void run() throws Exception {
        var mc = Minecraft.getInstance();
        for (var path : List.of("mixing/brass_ingot", "compacting/diorite_from_flint", "deploying/cogwheel",
                "item_application/andesite_casing_from_log", "mechanical_crafting/crushing_wheel",
                "sequenced_assembly/precision_mechanism", "sequenced_assembly/sturdy_sheet", "pressing/cardboard")) {
            var doc = RecipeSource.read(mc.getSingleplayerServer(), ResourceLocation.fromNamespaceAndPath("create", path));
            var before = doc.json();
            var editor = new RecipeEditorScreen(doc, null, "vjrm:conditions", null);
            mc.setScreen(editor);
            if (path.startsWith("compacting/")) editor.init(mc, 427, 240);
            var conditions = CreateConditions.read(before);
            var panel = (CreateConditionPanel) field(editor, "conditions");
            check(panel.visible() == !conditions.isEmpty(), "Condition visibility for " + path);
            if (conditions.isEmpty()) continue;
            var value = (Button) field(panel, "value");
            var layout = (RecipePreview.Layout) field(editor, "layout");
            check(layout != null, "Missing preview for " + path);
            check((int) field(editor, "previewX") + layout.getRect().getWidth() * (float) field(editor, "previewScale")
                    <= value.getX(), "Preview overlaps conditions for " + path);
            open(editor);
            editor.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0);
            check(mc.screen == editor && !panel.showing() && doc.json().equals(before), "Escape modified the draft");
            int index = 0;
            if (conditions.size() > 1) {
                click(editor, (Button) field(panel, "next"), 8);
                index = 1;
            }
            var condition = conditions.get(index);
            var choice = condition.kind() == CreateConditions.Kind.HEAT ? "superheated"
                    : condition.value().equals("true") ? "false" : "true";
            open(editor);
            int row = choice.equals("superheated") ? 2 : choice.equals("true") ? 1 : 0;
            click(editor, value, 20 + row * 16 + 8);
            check(!panel.showing() && doc.json().equals(CreateConditions.change(before, condition, choice)),
                    "Incorrect dropdown edit for " + path);
            check(field(editor, "layout") != null && field(editor, "layout") != layout, "Stale layout for " + path);
            if (condition.kind() == CreateConditions.Kind.HEAT) {
                open(editor);
                editor.keyPressed(GLFW.GLFW_KEY_DOWN, 0, 0);
                editor.keyPressed(GLFW.GLFW_KEY_ENTER, 0, 0);
                check(!doc.json().has("heat_requirement"), "Keyboard selection failed to remove heat");
            }
            if (index == 1) {
                click(editor, (Button) field(panel, "previous"), 8);
                check((int) field(panel, "index") == 0, "Step navigation lost the original sequence index");
            }
            doc.decode(mc.level.registryAccess());
            System.out.println("PASS Create dropdown/preview: " + path);
        }
    }
}
