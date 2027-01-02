package com.pureneko.vjrm.client;

import com.pureneko.vjrm.Vjrm;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.runtime.IJeiRuntime;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import net.minecraft.resources.Identifier;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.handlers.IGuiProperties;
import mezz.jei.api.gui.handlers.IGhostIngredientHandler;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.registration.IAdvancedRegistration;
import mezz.jei.api.recipe.advanced.IRecipeButtonControllerFactory;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.gui.buttons.*;
import mezz.jei.api.gui.inputs.IJeiUserInput;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.Recipe;
import com.pureneko.vjrm.recipe.RecipeDocument;
import java.util.*;

@JeiPlugin
public final class VjrmJeiPlugin implements IModPlugin {
    private static IJeiRuntime runtime;
    private static final JeiPreviewProvider PREVIEW=new JeiPreviewProvider();
    @Override public Identifier getPluginUid() { return Identifier.fromNamespaceAndPath(Vjrm.MOD_ID, "jei_plugin"); }
    @Override public void onRuntimeAvailable(IJeiRuntime runtime) { VjrmJeiPlugin.runtime = runtime; RecipePreview.install(PREVIEW); }
    @Override public void onRuntimeUnavailable() { runtime = null; PREVIEW.clearStationIcons(); RecipePreview.uninstall(PREVIEW); }
    @Override public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        registration.addGuiScreenHandler(RecipeEditorScreen.class, s -> {
            if(s.width<2 || s.height<2 || s.panelWidth()<2 || s.panelHeight()<2)return null;
            return new EditorProperties(s.guiLeft(),s.guiTop(),s.guiWidth(),s.guiHeight(),s.width,s.height);
        });
        registration.addGhostIngredientHandler(RecipeEditorScreen.class, new IGhostIngredientHandler<>() {
            public <I> List<Target<I>> getTargetsTyped(RecipeEditorScreen screen, ITypedIngredient<I> ingredient, boolean start) {
                List<Target<I>> targets = new ArrayList<>();
                for (var target : screen.dropTargets(ingredient.getIngredient())) targets.add(new Target<>() {
                    public Rect2i getArea() { return target.area(); }
                    public void accept(I value) { screen.accept(target, value); }
                });
                return targets;
            }
            public void onComplete() { }
        });
    }
    @Override public void registerAdvanced(IAdvancedRegistration registration) {
        registration.addRecipeButtonFactory(new IRecipeButtonControllerFactory() {
            public <T> IIconButtonController createButtonController(IRecipeLayoutDrawable<T> layout) {
                Identifier id = sourceId(layout.getRecipeCategory(),layout.getRecipe());
                if (id == null) return null;
                return new IIconButtonController() {
                    public boolean onPress(IJeiUserInput input) {
                        if (!input.isSimulate()) Minecraft.getInstance().execute(() -> {
                            var mc = Minecraft.getInstance();
                            var parent=mc.gui.screen();
                            RecipeSources.request(id,document->{
                                if(mc.gui.screen()==parent) mc.gui.setScreen(new RecipeEditorScreen(document,PREVIEW.category(layout.getRecipeCategory()),id+"_copy",parent,layout.getRecipe()).sourceRecipe(id.toString()));
                            },error->{if(mc.player!=null)mc.player.sendSystemMessage(Component.translatable("vjrm.error.copy",Component.translatable(error)));});
                        });
                        return true;
                    }
                    public void initState(IButtonState state) {
                        state.setIcon(registration.getJeiHelpers().getGuiHelper().createDrawableItemStack(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WRITABLE_BOOK)));
                        updateState(state);
                    }
                    public void updateState(IButtonState state){state.setVisible(VjrmClientConfig.copyButton());}
                    public void getTooltips(ITooltipBuilder tooltip) { tooltip.add(Component.translatable("vjrm.copy")); }
                };
            }
        });
    }
    @SuppressWarnings({"rawtypes","unchecked"})
    public static Identifier sourceId(IRecipeCategory category,Object display){
        try{var ids=category.getSourceRecipeIds(display);if(!ids.isEmpty())return (Identifier)ids.getFirst();}catch(RuntimeException ignored){}
        return RecipeIdentities.id(display);
    }
    @SuppressWarnings({"rawtypes","unchecked"})
    public static Optional<IRecipeLayoutDrawable<?>> sourceLayout(IRecipeCategory category,Object display){return sourceLayout(category,display,runtime);}
    @SuppressWarnings({"rawtypes","unchecked"})
    public static Optional<IRecipeLayoutDrawable<?>> sourceLayout(IRecipeCategory category,Object display,IJeiRuntime runtime){
        if(runtime==null||display==null)return Optional.empty();
        try{return (Optional)runtime.getRecipeManager().createRecipeLayoutDrawable(category,display,runtime.getJeiHelpers().getFocusFactory().getEmptyFocusGroup());}catch(RuntimeException ex){return Optional.empty();}
    }
    public record Template(String serializer,Identifier id,IRecipeCategory<?> category,Object display){
        public String label(){return serializer+" · "+category.getTitle().getString()+(proxy(category,serializer)?" · "+Component.translatable("vjrm.proxy").getString():"");}
    }
    @SuppressWarnings({"rawtypes","unchecked"})
    public static List<Template> templates(List<com.pureneko.vjrm.recipe.RecipeSource.Sample> samples){
        if(runtime==null)return List.of();
        Map<Identifier,String> ids=new HashMap<>();samples.forEach(s->ids.put(Identifier.parse(s.id()),s.serializer()));
        Map<String,Template> found=new TreeMap<>();
        for(var category:runtime.getRecipeManager().createRecipeCategoryLookup().get().toList()){
            try(var recipes=runtime.getRecipeManager().createRecipeLookup(category.getRecipeType()).get()){
                var iterator=recipes.iterator();
                while(iterator.hasNext()){
                    Object display=iterator.next();Identifier id=sourceId(category,display);String serializer=ids.get(id);
                    if(serializer!=null){String key=serializer+"/"+category.getRecipeType().getUid();found.putIfAbsent(key,new Template(serializer,id,category,display));}
                }
            }catch(RuntimeException ignored){ }
        }
        return List.copyOf(found.values());
    }
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static Optional<IRecipeLayoutDrawable<?>> layout(Recipe<?> recipe, mezz.jei.api.recipe.category.IRecipeCategory<?> preferred) {return layout(recipe,preferred,runtime);}
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static Optional<IRecipeLayoutDrawable<?>> layout(Recipe<?> recipe, mezz.jei.api.recipe.category.IRecipeCategory<?> preferred,IJeiRuntime runtime) {
        if (runtime == null) return Optional.empty();
        var categories = new ArrayList<mezz.jei.api.recipe.category.IRecipeCategory<?>>();
        if (preferred != null) categories.add(preferred);
        else categories.addAll(runtime.getRecipeManager().createRecipeCategoryLookup().get().toList());
        categories.sort(java.util.Comparator.comparingInt(c->categoryMatches(c,recipe,c==preferred)?0:1));
        var holder = new RecipeHolder<>(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.RECIPE,Identifier.fromNamespaceAndPath("vjrm", "preview")), recipe);
        for (var c : categories) {
            mezz.jei.api.recipe.category.IRecipeCategory category = c;
            Object value = category.getRecipeType().getRecipeClass().isInstance(holder) ? holder : recipe;
            if (!category.getRecipeType().getRecipeClass().isInstance(value)) continue;
            // RecipeHolder categories erase their type parameter. Restrict these to the actual serializer family.
            if(value==holder && !categoryMatches(category,recipe,c==preferred))continue;
            try {
                if (!category.isHandled(value)) continue;
                var found = runtime.getRecipeManager().createRecipeLayoutDrawable(category, value, runtime.getJeiHelpers().getFocusFactory().getEmptyFocusGroup());
                if (found.isPresent()) return Optional.of((IRecipeLayoutDrawable<?>)found.get());
            } catch (RuntimeException ignored) { }
        }
        return Optional.empty();
    }
    /** Create exposes conversions under a different category while keeping the original source id. */
    public static boolean proxy(IRecipeCategory<?> category,String serializer){
        if(category==null)return false;
        var uid=category.getRecipeType().getUid();
        if(!uid.getNamespace().equals("create"))return false;
        if(uid.getPath().startsWith("automatic_") || uid.getPath().equals("block_cutting"))return true;
        return !uid.toString().equals(createCategory(serializer));
    }
    private static String createCategory(String serializer){
        return switch(serializer){
            case "create:cutting" -> "create:sawing";
            case "create:compacting" -> "create:packing";
            case "create:splashing" -> "create:fan_washing";
            case "create:haunting" -> "create:fan_haunting";
            case "create:filling" -> "create:spout_filling";
            case "create:emptying" -> "create:draining";
            default -> serializer;
        };
    }
    private static boolean categoryMatches(IRecipeCategory<?> category,Recipe<?> recipe,boolean preferred){
        String serializer=net.minecraft.core.registries.BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer()).toString();
        var uid=category.getRecipeType().getUid();
        if(uid.getNamespace().equals("create"))return uid.toString().equals(createCategory(serializer));
        if(preferred)return true;
        var type=net.minecraft.core.registries.BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
        return uid.equals(type);
    }
    public static IJeiRuntime runtime() { return runtime; }
    private record EditorProperties(int guiLeft,int guiTop,int guiXSize,int guiYSize,int screenWidth,int screenHeight) implements IGuiProperties {
        public Class<? extends net.minecraft.client.gui.screens.Screen> screenClass(){return RecipeEditorScreen.class;}
    }
}
