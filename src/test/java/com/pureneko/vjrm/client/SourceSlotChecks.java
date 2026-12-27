package com.pureneko.vjrm.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.pureneko.vjrm.recipe.RecipeDocument;
import com.pureneko.vjrm.recipe.RecipeSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.Recipe;
import java.util.*;
import static com.pureneko.vjrm.client.EditorFeatureChecks.*;

/** Use the installed viewer's real slots, with the same fixed source display on each refresh. */
final class SourceSlotChecks {
    static void run()throws Exception{
        var mc=Minecraft.getInstance();
        var viewer=(RecipePreview.Provider)RecipePreview.hooks();
        var fixed=RecipeDocument.template("smelting").json();
        fixed.add("ingredient",JsonParser.parseString("{\"item\":\"minecraft:iron_ingot\"}"));
        var display=new RecipeDocument(fixed);
        var recipe=display.decode(mc.level.registryAccess());
        var category=viewer.layout(recipe,null,display).orElseThrow().getRecipeCategory();
        var previous=mc.screen;
        try{
            RecipePreview.install(new RecipePreview.Provider(){
                public RecipePreview.Category category(Object value){return viewer.category(value);}
                public Optional<RecipePreview.Layout> layout(Recipe<?> current,RecipePreview.Category preferred,RecipeDocument draft){return Optional.empty();}
                public Optional<RecipePreview.Layout> sourceLayout(RecipePreview.Category preferred,Object source){return viewer.layout(recipe,null,display);}
                public List<RecipePreview.Template> templates(List<RecipeSource.Sample> samples){return List.of();}
            });
            for(boolean nested:new boolean[]{false,true}){
                var full=RecipeDocument.template("smelting").json();
                if(nested)full.add("machine",JsonParser.parseString("{\"inputs\":[{\"item\":\"minecraft:iron_ingot\"},{\"item\":\"minecraft:lapis_lazuli\"}]}"));
                else full.add("extra_input",fixed.get("ingredient").deepCopy());
                var reduced=full.deepCopy();
                if(nested)reduced.getAsJsonObject("machine").getAsJsonArray("inputs").remove(0);
                else reduced.remove("extra_input");
                var doc=new RecipeDocument(full);
                var editor=new RecipeEditorScreen(doc,category,"vjrm:optional_inputs",null,display);
                mc.setScreen(editor);
                check((boolean)field(editor,"usingSourceLayout"),"Expected a fixed source preview");
                String path=nested?"machine/inputs/0":"extra_input";
                var target=editor.dropTargets(new ItemStack(Items.IRON_INGOT)).stream().filter(t->t.field().label().equals(path)).findFirst().orElseThrow().area();
                int x=target.getX()+target.getWidth()/2,y=target.getY()+target.getHeight()/2;
                apply(editor,reduced);
                verify(editor,nested,x,y);
                if(!nested){
                    var metadata=full.deepCopy();
                    var input=metadata.getAsJsonObject("extra_input");
                    input.remove("item");input.addProperty("count",2);
                    apply(editor,metadata);
                    verify(editor,false,x,y);
                }
                apply(editor,full);
                check(shows(input(editor),Items.IRON_INGOT),"Restoring deleted input failed");
                editor.mouseClicked(x,y,1);
                check(doc.json().equals(reduced),"Right-click changed unrelated fields");
                verify(editor,nested,x,y);
            }
            System.out.println("PASS fixed viewer inputs: JSON deletion, empty tooltip, restore, right-click, nested array shift");
        }finally{RecipePreview.install(viewer);mc.setScreen(previous);}
    }
    private static RecipePreview.Slot input(RecipeEditorScreen editor)throws Exception{
        return slots(editor).stream().filter(s->s.getRole()==RecipePreview.Role.INPUT).findFirst().orElseThrow();
    }
    private static void verify(RecipeEditorScreen editor,boolean nested,int x,int y)throws Exception{
        for(int i=0;i<25;i++)editor.tick();
        var slot=input(editor);
        if(nested){check(shows(slot,Items.LAPIS_LAZULI),"Array input did not shift after deletion");return;}
        check(slot.getDisplayedIngredient().isEmpty()&&slot.tooltip().isEmpty(),"Deleted fixed input still visible");
        check(editor.dropTargets(new ItemStack(Items.STONE)).stream().noneMatch(t->t.area().contains(x,y)),"Deleted input still accepts drops");
        editor.mouseClicked(x,y,1);
        check(Component.translatable("vjrm.unbound").equals(field(editor,"clickReason")),"Missing unbound hint");
    }
    private static Button button(Screen screen,String key){
        return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b->b.getMessage().equals(Component.translatable(key))).findFirst().orElseThrow();
    }
    private static void apply(RecipeEditorScreen editor,JsonObject json)throws Exception{
        button(editor,"vjrm.json").onPress();
        var draft=(JsonDraftScreen)Minecraft.getInstance().screen;
        ((JsonEditBox)field(draft,"box")).setValue(json.toString());
        button(draft,"vjrm.json.format").onPress();
        var apply=button(draft,"vjrm.apply");
        check(apply.active,"Valid machine JSON was rejected");apply.onPress();
        check(Minecraft.getInstance().screen==editor,"JSON edit did not return to the machine editor");
    }
    private static List<RecipePreview.Slot> slots(RecipeEditorScreen editor)throws Exception{
        return ((RecipePreview.Layout)field(editor,"layout")).getRecipeSlotsView().getSlotViews();
    }
    private static boolean shows(RecipePreview.Slot slot,Item item){
        return slot.getDisplayedIngredient().map(v->v.getIngredient() instanceof ItemStack s&&s.is(item)).orElse(false);
    }
}
