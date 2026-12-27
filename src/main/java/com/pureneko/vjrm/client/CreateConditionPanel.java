package com.pureneko.vjrm.client;

import com.pureneko.vjrm.recipe.CreateConditions.Condition;
import com.pureneko.vjrm.recipe.CreateConditions.Kind;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** The controls live inside the scaled editor, outside the viewer's recipe and ingredient hit boxes. */
final class CreateConditionPanel {
    static final int WIDTH = 100;
    private static final int ROW = 16;
    private final int x, y;
    private final Button value, previous, next;
    private final BiConsumer<Condition, String> apply;
    private List<Condition> entries = List.of();
    private int index, highlighted;
    private int lastMouseX, lastMouseY;
    private boolean open;

    CreateConditionPanel(int x, int y, Consumer<Button> register, BiConsumer<Condition, String> apply) {
        this.x = x;
        this.y = y;
        this.apply = apply;
        previous = Button.builder(Component.literal("<"), b -> move(-1)).bounds(x, y, 17, 16).build();
        next = Button.builder(Component.literal(">"), b -> move(1)).bounds(x + WIDTH - 17, y, 17, 16).build();
        previous.setTooltip(Tooltip.create(text("previous")));
        next.setTooltip(Tooltip.create(text("next")));
        value = Button.builder(Component.empty(), b -> toggle()).bounds(x, y + 14, WIDTH, 18).build();
        register.accept(previous);
        register.accept(next);
        register.accept(value);
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("vjrm.create." + key, args);
    }

    private Condition current() { return entries.get(index); }
    private String kind() { return current().kind().name().toLowerCase(Locale.ROOT); }
    private List<String> choices() {
        return current().kind() == Kind.HEAT ? List.of("none", "heated", "superheated") : List.of("false", "true");
    }
    private Component label(String choice) {
        return choices().contains(choice) ? text(kind() + "." + choice) : text("unknown");
    }

    void update(List<Condition> conditions) {
        open = false;
        int step = visible() ? current().step() : -1;
        entries = conditions;
        index = 0;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).step() == step) index = i;
        }
        value.visible = visible();
        previous.visible = next.visible = entries.size() > 1;
        if (visible()) updateButtons();
    }

    private void move(int delta) {
        open = false;
        index = Math.floorMod(index + delta, entries.size());
        updateButtons();
    }

    private void updateButtons() {
        value.setY(y + (current().step() < 0 ? 14 : 34));
        value.setMessage(label(current().value()).copy().append(open ? " ▲" : " ▼"));
        value.setTooltip(open ? null : Tooltip.create(text(kind() + ".hint")));
    }

    boolean visible() { return !entries.isEmpty(); }
    boolean showing() { return open; }

    private void toggle() {
        open = !open;
        highlighted = Math.max(0, choices().indexOf(current().value()));
        lastMouseX = Integer.MIN_VALUE;
        updateButtons();
    }

    private void select(int row) {
        String choice = choices().get(row);
        toggle();
        if (!choice.equals(current().value())) apply.accept(current(), choice);
    }

    private int rowAt(double mouseX, double mouseY) {
        double offset = mouseY - (value.getY() + 20);
        return mouseX >= x && mouseX < x + WIDTH && offset >= 0 && offset < choices().size() * ROW
                ? (int) offset / ROW : -1;
    }

    boolean popupClick(double mouseX, double mouseY, int button) {
        if (!open) return false;
        int row = rowAt(mouseX, mouseY);
        if (row >= 0 && button == 0) select(row);
        else toggle();
        // Dismissing the menu must not edit a slot behind it.
        return true;
    }

    boolean popupKey(int key) {
        if (!open) return false;
        switch (key) {
            case GLFW.GLFW_KEY_ESCAPE -> toggle();
            case GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN ->
                    highlighted = Math.floorMod(highlighted + (key == GLFW.GLFW_KEY_DOWN ? 1 : -1), choices().size());
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER, GLFW.GLFW_KEY_SPACE -> select(highlighted);
            case GLFW.GLFW_KEY_TAB -> { toggle(); return false; }
            default -> { return false; }
        }
        return true;
    }

    void render(GuiGraphics g, Font font, int mouseX, int mouseY) {
        if (!visible()) return;
        if (current().step() >= 0) {
            g.drawCenteredString(font, text("step", current().step() + 1), x + WIDTH / 2, y + 4, 0xFFBBD5F4);
        }
        g.drawCenteredString(font, text(kind()), x + WIDTH / 2, value.getY() - 12, 0xFFE6E9F0);
        if (!open) return;
        int top = value.getY() + 20;
        // A stationary pointer must not override a selection made with the arrow keys.
        if (mouseX != lastMouseX || mouseY != lastMouseY) {
            int row = rowAt(mouseX, mouseY);
            if (row >= 0) highlighted = row;
            lastMouseX = mouseX;
            lastMouseY = mouseY;
        }
        var options = choices();
        g.pose().pushPose();
        g.pose().translate(0, 0, 450);
        g.fill(x - 1, top - 1, x + WIDTH + 1, top + options.size() * ROW + 1, 0xFF91969F);
        for (int i = 0; i < options.size(); i++) {
            int rowY = top + i * ROW;
            boolean selected = options.get(i).equals(current().value());
            boolean active = i == highlighted;
            g.fill(x, rowY, x + WIDTH, rowY + ROW, active ? 0xFF39485C : 0xFF10141C);
            if (selected) g.fill(x + 2, rowY + 3, x + 4, rowY + ROW - 3, 0xFF79DBAC);
            g.drawString(font, label(options.get(i)), x + 8, rowY + 4, selected ? 0xFF93F1C2 : 0xFFFFFFFF);
        }
        g.pose().popPose();
    }
}
