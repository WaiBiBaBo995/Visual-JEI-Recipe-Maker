package com.pureneko.vjrm.client;

import com.pureneko.vjrm.recipe.RecipeDocument;
import dev.emi.emi.api.recipe.*;
import dev.emi.emi.api.stack.*;
import dev.emi.emi.api.neoforge.NeoForgeEmiStack;
import dev.emi.emi.api.widget.*;
import dev.emi.emi.recipe.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.fluids.FluidStack;
import java.lang.reflect.Field;
import java.util.*;
import java.util.stream.Stream;

/** Renders the recipe's complete EMI widget tree, including JEMI backgrounds and extras. */
final class EmiNativePreview implements RecipePreview.Layout,WidgetHolder {
    private final EmiRecipe recipe;
    private final List<Widget> widgets=new ArrayList<>();
    private final Map<SlotWidget,NativeSlot> slotViews=new IdentityHashMap<>();
    private final RecipePreview.Slots slots;
    private final RecipePreview.Category category;
    EmiNativePreview(EmiRecipe recipe){
        this.recipe=recipe;
        var c=recipe.getCategory();category=new RecipePreview.Category(c,new RecipePreview.Type(c.getId()),c.getName());
        recipe.addWidgets(this);
        var out=new ArrayList<RecipePreview.Slot>();
        for(var widget:widgets)if(widget instanceof SlotWidget slot){
            var view=new NativeSlot(slot,role(slot));
            slotViews.put(slot,view);
            out.add(view);
        }
        slots=new RecipePreview.Slots(List.copyOf(out));
    }
    static Optional<RecipePreview.Layout> rebuild(Recipe<?> recipe,RecipeDocument document){
        // Vanilla constructors must not swallow modded subclasses such as Create mechanical crafting.
        EmiRecipe display=switch(document.type()){
            case "minecraft:crafting_shaped"->new EmiShapedRecipe((ShapedRecipe)recipe);
            case "minecraft:crafting_shapeless"->new EmiShapelessRecipe((ShapelessRecipe)recipe);
            case "minecraft:smelting"->new EmiCookingRecipe((AbstractCookingRecipe)recipe,VanillaEmiRecipeCategories.SMELTING,1,false);
            case "minecraft:blasting"->new EmiCookingRecipe((AbstractCookingRecipe)recipe,VanillaEmiRecipeCategories.BLASTING,2,false);
            case "minecraft:smoking"->new EmiCookingRecipe((AbstractCookingRecipe)recipe,VanillaEmiRecipeCategories.SMOKING,2,false);
            case "minecraft:campfire_cooking"->new EmiCookingRecipe((AbstractCookingRecipe)recipe,VanillaEmiRecipeCategories.CAMPFIRE_COOKING,1,true);
            case "minecraft:stonecutting"->new EmiStonecuttingRecipe((StonecutterRecipe)recipe);
            case "minecraft:smithing_transform"->{
                yield new EmiSmithingRecipe(ingredient(document,"template"),ingredient(document,"base"),ingredient(document,"addition"),EmiStack.of(recipe.getResultItem(Minecraft.getInstance().level.registryAccess())),null);
            }
            default->null;
        };
        return display==null?Optional.empty():Optional.of(new EmiNativePreview(display));
    }
    private static EmiIngredient ingredient(RecipeDocument document,String path){
        var field=document.fields().stream().filter(f->f.label().equals(path)).findFirst().orElseThrow();
        return EmiIngredient.of(document.values(field,Minecraft.getInstance().level.registryAccess()).stream().filter(ItemStack.class::isInstance).map(ItemStack.class::cast).map(EmiStack::of).toList());
    }
    public int getWidth(){return Math.max(1,recipe.getDisplayWidth());}
    public int getHeight(){return Math.max(1,recipe.getDisplayHeight());}
    public <T extends Widget> T add(T widget){widgets.add(widget);return widget;}
    @Override public SlotWidget addSlot(EmiIngredient stack,int x,int y){
        if(recipe instanceof EmiShapedRecipe||recipe instanceof EmiShapelessRecipe)return add(new CraftingSlot(stack,x,y));
        return WidgetHolder.super.addSlot(stack,x,y);
    }
    // Keep EMI's widget geometry and renderer while controlling only the preview stack.
    private static final class CraftingSlot extends SlotWidget {
        private EmiIngredient display;
        CraftingSlot(EmiIngredient stack,int x,int y){super(stack,x,y);}
        @Override public EmiIngredient getStack(){return display==null?super.getStack():display;}
    }
    public Rect2i getRect(){return new Rect2i(0,0,getWidth(),getHeight());}
    public RecipePreview.Category getRecipeCategory(){return category;}
    public RecipePreview.Slots getRecipeSlotsView(){return slots;}
    public Object nativeLayout(){return recipe;}
    public void drawRecipe(GuiGraphics g,int mx,int my){
        float delta=Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        for(var widget:widgets){
            g.pose().pushPose();
            try{
                // Generated widgets can recreate their own stack, so suppress the stack at draw time.
                var view=slotViews.get(widget);
                if(view!=null&&view.cleared())view.widget.drawBackground(g,mx,my,delta);
                else widget.render(g,mx,my,delta);
            }finally{g.pose().popPose();}
        }
    }
    private RecipePreview.Role role(SlotWidget slot){
        if(ModList.get().isLoaded("jei")){
            var jemi=EmiJemiPreview.role(slot);if(jemi.isPresent())return jemi.get();
        }
        if(slot.getRecipe()!=null)return RecipePreview.Role.OUTPUT;
        var stack=slot.getStack();
        if(recipe.getCatalysts().stream().anyMatch(s->EmiIngredient.areEqual(s,stack)))return RecipePreview.Role.CATALYST;
        if(recipe instanceof EmiCraftingRecipe||recipe.getInputs().stream().anyMatch(s->EmiIngredient.areEqual(s,stack)))return RecipePreview.Role.INPUT;
        return RecipePreview.Role.RENDER_ONLY;
    }
    private static List<Object> values(EmiIngredient value){
        return value.getEmiStacks().stream().map(VjrmEmiPlugin::ingredient).filter(Objects::nonNull).toList();
    }
    private static final class NativeSlot implements RecipePreview.Slot {
        private final SlotWidget widget;
        private final RecipePreview.Role role;
        private String path;
        private List<?> override;
        private static Field stackField;
        NativeSlot(SlotWidget widget,RecipePreview.Role role){this.widget=widget;this.role=role;}
        public String fieldPath(){return path;}
        public void setCraftingInput(String path,List<?> values){
            this.path=path;
            if(widget instanceof CraftingSlot cell){
                override=List.copyOf(values);
                cell.display=EmiIngredient.of(values.stream().map(item->EmiStack.of((ItemStack)item)).toList());
            }else override(values);
        }
        public Rect2i getRect(){var b=widget.getBounds();return new Rect2i(b.x(),b.y(),b.width(),b.height());}
        public RecipePreview.Role getRole(){return role;}
        public Stream<RecipePreview.Value> getAllIngredients(){return (override==null?values(widget.getStack()):override).stream().map(RecipePreview.Value::new);}
        public Optional<RecipePreview.Value> getDisplayedIngredient(){
            if(path==null)return RecipePreview.Slot.super.getDisplayedIngredient();
            if(cleared())return Optional.empty();
            var shown=widget.getStack();
            // EMI cycles a list of alternatives once per second.
            if(shown instanceof ListEmiIngredient list&&!list.getIngredients().isEmpty()){
                var choices=list.getIngredients();
                shown=choices.get((int)(System.currentTimeMillis()/1000%choices.size()));
            }
            return Optional.ofNullable(VjrmEmiPlugin.ingredient(shown)).map(RecipePreview.Value::new);
        }
        public Object nativeSlot(){return widget;}
        private boolean cleared(){return override!=null&&override.isEmpty();}
        public List<net.minecraft.network.chat.Component> tooltip(){
            if(cleared())return List.of();
            if(path!=null)return RecipePreview.Slot.super.tooltip();
            var stacks=widget.getStack().getEmiStacks();
            return IngredientTooltips.identify(stacks.isEmpty()?List.of():stacks.getFirst().getTooltipText(),getDisplayedIngredient().map(RecipePreview.Value::getIngredient).orElse(null));
        }
        public void override(List<?> values){
            if(values.isEmpty()){override=List.of();return;}
            // Only freshly created preview widgets are changed. Reuse their own renderers, tank
            // geometry, backgrounds and overlays instead of replacing them with generic slots.
            var stacks=values.stream().map(v->v instanceof ItemStack i?EmiStack.of(i):v instanceof FluidStack f?NeoForgeEmiStack.of(f):VjrmEmiPlugin.chemicalStack(v)).toList();
            EmiIngredient changed=EmiIngredient.of(stacks,stacks.getFirst().getAmount()).setChance(widget.getStack().getChance());
            if(EmiIngredient.areEqual(widget.getStack(),changed)&&widget.getStack().getAmount()==changed.getAmount()){override=List.copyOf(values);return;}
            try{
                if(stackField==null){stackField=SlotWidget.class.getDeclaredField("stack");stackField.setAccessible(true);}
                stackField.set(widget,changed);
                if(!EmiIngredient.areEqual(widget.getStack(),changed))throw new IllegalStateException("This generated EMI slot cannot display an override");
                override=List.copyOf(values);
            }catch(ReflectiveOperationException ex){throw new IllegalStateException("Cannot update the EMI preview slot",ex);}
        }
    }
}
