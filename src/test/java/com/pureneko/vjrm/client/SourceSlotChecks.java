package com.pureneko.vjrm.client;

import com.mojang.blaze3d.platform.InputConstants;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.pureneko.vjrm.recipe.RecipeDocument;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.*;
import java.util.List;
import static com.pureneko.vjrm.client.EditorFeatureChecks.*;

/** Fixed viewer slots stay on screen as the user removes optional machine inputs. */
final class SourceSlotChecks {
    static final List<Item> INPUTS=List.of(Items.IRON_INGOT,Items.REDSTONE,Items.LAPIS_LAZULI,Items.GOLD_INGOT);

    private static Button button(Screen screen,String key){
        return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.getMessage().equals(Component.translatable(key))).findFirst().orElseThrow();
    }
    private static void apply(RecipeEditorScreen editor,JsonObject json)throws Exception{
        button(editor,"vjrm.json").onPress(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_RETURN,InputConstants.KEYCODE_RETURN,0));
        var draft=(JsonDraftScreen)Minecraft.getInstance().gui.screen();
        ((JsonEditBox)field(draft,"box")).setValue(json.toString());
        button(draft,"vjrm.json.format").onPress(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_RETURN,InputConstants.KEYCODE_RETURN,0));
        var apply=button(draft,"vjrm.apply");
        check(apply.active,"Valid machine JSON was rejected");apply.onPress(new net.minecraft.client.input.KeyEvent(InputConstants.KEY_RETURN,InputConstants.KEYCODE_RETURN,0));
        check(Minecraft.getInstance().gui.screen()==editor,"JSON edit did not return to the machine editor");
    }
    private static List<RecipePreview.Slot> slots(RecipeEditorScreen editor)throws Exception{
        return ((RecipePreview.Layout)field(editor,"layout")).getRecipeSlotsView().getSlotViews();
    }
    private static boolean shows(RecipePreview.Slot slot,Item item){
        return slot.getDisplayedIngredient().map(v->v.getIngredient() instanceof ItemStack s&&s.is(item)).orElse(false);
    }
    private record Position(int index,int x,int y){
        static Position of(RecipeEditorScreen editor,Item item)throws Exception{
            var slots=slots(editor);
            var slot=slots.stream().filter(s->shows(s,item)).findFirst().orElseThrow(()->new AssertionError("Missing source slot for "+item));
            var r=slot.getRect();float scale=(float)field(editor,"uiScale"),preview=(float)field(editor,"previewScale");
            return new Position(slots.indexOf(slot),Math.round(((int)field(editor,"previewX")+(r.getX()+r.getWidth()/2f)*preview)*scale),
                    Math.round(((int)field(editor,"previewY")+(r.getY()+r.getHeight()/2f)*preview)*scale));
        }
        void bound(RecipeEditorScreen editor,Item item,String path)throws Exception{
            check(shows(slots(editor).get(index),item),"Wrong displayed ingredient for "+path);
            check(editor.dropTargets(new ItemStack(item)).stream().anyMatch(t->t.area().contains(x,y)&&t.field().label().equals(path)),"Missing drop target for "+path);
        }
        void unbound(RecipeEditorScreen editor,Item retained,RecipePreview.Role role,String reason)throws Exception{
            var slot=slots(editor).get(index);
            check(slot.getRole()==role,"Unexpected role at slot "+index);
            if(retained==null)check(slot.getDisplayedIngredient().isEmpty()&&slot.tooltip().isEmpty(),"Deleted input still visible at slot "+index);
            else check(shows(slot,retained),"Unrelated source slot lost its ingredient at "+index);
            check(editor.dropTargets(new ItemStack(Items.STONE)).stream().noneMatch(t->t.area().contains(x,y)),"Unexpected drop target at "+index);
            editor.mouseClicked(x,y,InputConstants.MOUSE_BUTTON_LEFT);
            check(slot==field(editor,"selectedSlot")&&Component.translatable(reason).equals(field(editor,"status")),"Incorrect selection hint at "+index);
            editor.mouseClicked(x,y,InputConstants.MOUSE_BUTTON_RIGHT);
            check(Component.translatable(reason).equals(field(editor,"clickReason")),"Incorrect right-click reason at "+index);
        }
    }
    static void run()throws Exception{
        // This JEI category only accepts the original display. The smelting codec tolerates
        // optional extensions, including the compact input lists used in 26.3.
        var source=RecipeDocument.template("smelting");
        var display=source.decode(Minecraft.getInstance().level.registryAccess());
        var category=new PortRawRecipeChecks.Category(){
            @Override public boolean isHandled(Recipe<?> recipe){return recipe==display;}
            @Override public void setRecipe(IRecipeLayoutBuilder builder,Recipe<?> recipe,IFocusGroup focus){
                int x=6;
                for(var item:INPUTS){
                    builder.addSlot(RecipeIngredientRole.INPUT,x,24).add(new ItemStack(item));
                    x+=21;
                }
                builder.addSlot(RecipeIngredientRole.CRAFTING_STATION,x,24).add(new ItemStack(Items.COAL));
                builder.addSlot(RecipeIngredientRole.OUTPUT,135,24).add(new ItemStack(Items.STONE));
            }
        };
        var full=source.json();
        full.addProperty("extra_input","minecraft:iron_ingot");
        full.add("machine",JsonParser.parseString("{\"ingredients\":[\"minecraft:redstone\",\"minecraft:lapis_lazuli\"]}"));
        var document=new RecipeDocument(full);
        var editor=new RecipeEditorScreen(document,category,"vjrm:optional_inputs",null,display);
        Minecraft.getInstance().gui.setScreen(editor);
        check((boolean)field(editor,"usingSourceLayout"),"Expected a fixed source preview");
        var extra=Position.of(editor,Items.IRON_INGOT);var first=Position.of(editor,Items.REDSTONE);
        var last=Position.of(editor,Items.LAPIS_LAZULI);var reference=Position.of(editor,Items.GOLD_INGOT);
        var catalyst=Position.of(editor,Items.COAL);
        extra.bound(editor,Items.IRON_INGOT,"extra_input");
        first.bound(editor,Items.REDSTONE,"machine/ingredients/0");
        last.bound(editor,Items.LAPIS_LAZULI,"machine/ingredients/1");

        var reduced=full.deepCopy();reduced.remove("extra_input");
        reduced.getAsJsonObject("machine").getAsJsonArray("ingredients").remove(0);
        apply(editor,reduced);
        for(int i=0;i<25;i++)editor.tick();
        first.bound(editor,Items.LAPIS_LAZULI,"machine/ingredients/0");
        extra.unbound(editor,null,RecipePreview.Role.INPUT,"vjrm.unbound");
        last.unbound(editor,null,RecipePreview.Role.INPUT,"vjrm.unbound");
        reference.unbound(editor,Items.GOLD_INGOT,RecipePreview.Role.INPUT,"vjrm.unbound");
        catalyst.unbound(editor,Items.COAL,RecipePreview.Role.CATALYST,"vjrm.error.catalyst");
        check(document.json().equals(reduced),"Clicking unbound or catalyst slots changed the draft");

        var empty=full.deepCopy();empty.add("extra_input",new JsonObject());
        apply(editor,empty);
        extra.unbound(editor,null,RecipePreview.Role.INPUT,"vjrm.unbound");
        empty.getAsJsonObject("extra_input").addProperty("count",2);
        apply(editor,empty);
        extra.unbound(editor,null,RecipePreview.Role.INPUT,"vjrm.unbound");
        apply(editor,full);
        extra.bound(editor,Items.IRON_INGOT,"extra_input");
        last.bound(editor,Items.LAPIS_LAZULI,"machine/ingredients/1");
        editor.mouseClicked(extra.x(),extra.y(),InputConstants.MOUSE_BUTTON_RIGHT);
        editor.mouseClicked(first.x(),first.y(),InputConstants.MOUSE_BUTTON_RIGHT);
        check(document.json().equals(reduced),"Right-click did not remove exactly the two optional inputs");
        first.bound(editor,Items.LAPIS_LAZULI,"machine/ingredients/0");
        extra.unbound(editor,null,RecipePreview.Role.INPUT,"vjrm.unbound");
        last.unbound(editor,null,RecipePreview.Role.INPUT,"vjrm.unbound");
        System.out.println("PASS optional machine inputs: JSON removal, refresh, catalyst isolation, restore, right-click and nested index shift");
    }
}
