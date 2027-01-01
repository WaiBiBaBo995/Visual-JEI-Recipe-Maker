package com.pureneko.vjrm.client;

import com.google.gson.*;
import com.pureneko.vjrm.recipe.RecipeDocument;
import com.pureneko.vjrm.recipe.CraftingGrid;
import com.pureneko.vjrm.recipe.CreateConditions;
import com.pureneko.vjrm.recipe.RecipeFieldProfiles;
import com.pureneko.vjrm.recipe.JsonFieldPaths;
import java.io.IOException;
import com.pureneko.vjrm.recipe.ChemicalSupport;
import com.pureneko.vjrm.recipe.RecipeDocument.Field;
import com.pureneko.vjrm.export.DatapackExporter;
import com.pureneko.vjrm.export.ScriptExporter;
import com.pureneko.vjrm.recipe.GtRecipeSupport;
import com.pureneko.vjrm.recipe.GtRecipeScript;
import com.pureneko.vjrm.network.RecipeNetwork;
import com.pureneko.vjrm.client.RecipePreview.Layout;
import com.pureneko.vjrm.client.RecipePreview.Slot;
import com.pureneko.vjrm.client.RecipePreview.Role;
import com.pureneko.vjrm.client.RecipePreview.Category;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;

public final class RecipeEditorScreen extends Screen {
    public record DropTarget(Rect2i area, Field field, Slot slot) { }
    private final Screen parent;
    private RecipeDocument document;
    private RecipeFieldProfiles profiles;
    private String profileContext;
    private Component profileError;
    @FunctionalInterface private interface ProfileChange { void run(RecipeFieldProfiles profiles) throws IOException; }
    private RecipeFieldProfiles profiles() throws IOException {
        if(profiles==null)profiles=new RecipeFieldProfiles(minecraft.gameDirectory.toPath().resolve("config/vjrm/field_profiles.json"));
        return profiles;
    }
    private void saveProfile(ProfileChange change) {
        try{change.run(profiles());profileError=null;}
        catch(IOException ex){profileError=t("profiles.error");throw new IllegalArgumentException("vjrm.profiles.error",ex);}
    }
    private void restoreProfileFields() {
        try{
            for(var field:profiles().fields(document.type()))if(JsonFieldPaths.exists(document.json(),field.path())){
                try{document.addManualField(field);}catch(IllegalArgumentException ignored){ }
            }
            profileError=null;
        }catch(IOException ex){profileError=t("profiles.error");}
    }
    private String profileLayout() {
        var rect=layout.getRect();
        var slots=drawSlots().stream().map(slot->{var r=slot.getRect();return new RecipeFieldProfiles.Slot(slot.getRole().name(),r.getX(),r.getY(),r.getWidth(),r.getHeight());}).toList();
        return RecipeFieldProfiles.layoutKey(RecipePreview.providerId(),layout.getRecipeCategory().getRecipeType().getUid().toString(),usingSourceLayout,rect.getWidth(),rect.getHeight(),slots);
    }
    private void restoreProfileBindings() {
        String key=profileLayout(),context=document.type()+":"+key;
        if(!context.equals(profileContext)){manualBindings.clear();sourceBindings.clear();profileContext=context;}
        try{
            manualBindings.putAll(profiles().bindings(document.type(),key));
            manualBindings.entrySet().removeIf(e->e.getKey()<0||e.getKey()>=drawSlots().size()||fields.stream().noneMatch(f->f.label().equals(e.getValue())));
        }catch(IOException ex){profileError=t("profiles.error");}
    }
    private void bindSelected() {
        if(selectedSlot==null||selected==null){status=t("select_slot");return;}
        int index=drawSlots().indexOf(selectedSlot);
        try{
            if(!selected.path().getFirst().equals("$crafting"))saveProfile(store->store.bind(document.type(),profileLayout(),index,selected.label()));
            manualBindings.put(index,selected.label());repeatedBindings.remove(selected.label());bindings.put(selectedSlot,selected);status=t("bound",selected.label());
            if(usingSourceLayout){sourceBindings.put(index,selected);clearedSourceSlots.remove(selectedSlot);}
        }catch(IllegalArgumentException ex){status=t("profiles.error");}
    }
    private void resetProfile() {
        saveProfile(store->store.reset(document.type()));
        for(var field:document.manualFields())document.removeManualField(field.path());
        manualBindings.clear();sourceBindings.clear();selected=null;status=t("profiles.reset_done");
    }
    java.util.List<RecipeDocument.Field> annotationFields(){return document.manualFields();}
    private Category preferred;
    private Layout layout;
    private String scriptText;
    private Object sourceDisplay;
    private RecipeDocument sourceDocument;
    private boolean usingSourceLayout;
    private boolean showConditionHint;
    private final Map<String,List<Field>> repeatedBindings=new HashMap<>();
    private final Map<Integer,Field> sourceBindings=new HashMap<>();
    private final Set<Slot> clearedSourceSlots=new HashSet<>();
    private float uiScale=1;
    private ItemStack draggedInventory=ItemStack.EMPTY;
    private double dragStartX,dragStartY;
    private boolean inventoryDragging;
    private List<Field> fields = List.of();
    private final Map<Slot, Field> bindings = new LinkedHashMap<>();
    private final Map<Integer, String> manualBindings = new HashMap<>();
    private Field selected;
    private Slot selectedSlot;
    private EditBox idBox, valueBox, countBox;
    private DatapackNameBox packBox;
    private CreateConditionPanel conditions;
    private Button craftingButton;
    private List<Slot> craftingSlots = List.of();
    private final List<Integer> shapelessPositions = new ArrayList<>();
    private int packSuggestionEpoch;
    private boolean disabling;
    private Button fieldButton, overwriteButton, serverButton, clientButton;
    private String recipeId = "vjrm:my_recipe", value = "", amount = "1";
    private String targetPack = "vjrm_generated";
    private String overrideSource = "";
    private String sourceRecipeId = "";
    private boolean overwrite;
    private Component status = Component.translatable("vjrm.help");
    private float previewScale = 1;
    private int previewX, previewY;
    private Component clickReason;
    private int reasonX,reasonY;
    private long reasonUntil;
    public RecipeEditorScreen() { this(RecipeDocument.template("crafting_shaped"), null, "vjrm:my_recipe", null); }
    public RecipeEditorScreen(RecipeDocument document, Object preferred, String id, Screen parent) {
        this(document,preferred,id,parent,null);
    }
    public RecipeEditorScreen(RecipeDocument document,Object preferred,String id,Screen parent,Object sourceDisplay){
        super(Component.translatable("screen.vjrm.editor"));this.document=document;this.preferred=RecipePreview.category(preferred);recipeId=id;this.parent=parent;this.sourceDisplay=sourceDisplay;sourceDocument=new RecipeDocument(document.json());
    }
    public RecipeEditorScreen targetPack(String pack,boolean replace){return targetPack(pack,replace,"");}
    public RecipeEditorScreen targetPack(String pack,boolean replace,String source){targetPack=pack;overwrite=replace;overrideSource=source;return this;}
    public String overrideSource(){return overrideSource;}
    public RecipeEditorScreen sourceRecipe(String id){sourceRecipeId=id;return this;}
    public int panelWidth() { return 322; }
    public int panelHeight() { return 414; }
    public int panelX() { return Math.round((width/uiScale-panelWidth())/2); }
    public int panelY() { return Math.round((height/uiScale-panelHeight())/2); }
    public int guiLeft(){return Math.round(panelX()*uiScale);}
    public int guiTop(){return Math.round(panelY()*uiScale);}
    public int guiWidth(){return Math.round(panelWidth()*uiScale);}
    public int guiHeight(){return Math.round(panelHeight()*uiScale);}
    private int controlsY() { return panelY()+panelHeight()-226; }
    public void loadTemplate(RecipeDocument document,Object category,Object display){
        shapelessPositions.clear();
        this.document=new RecipeDocument(document.json());sourceDocument=new RecipeDocument(document.json());preferred=RecipePreview.category(category);sourceDisplay=display;sourceBindings.clear();manualBindings.clear();selected=null;status=t("template_hint");
    }
    private Component t(String key,Object... args) {
        Object[] translated=Arrays.stream(args).map(a->a instanceof String s && s.startsWith("vjrm.error.")?Component.translatable(s):a).toArray();
        return Component.translatable("vjrm."+key,translated);
    }
    private Button button(int x,int y,int w,String key,Button.OnPress press) { return addRenderableWidget(Button.builder(t(key),press).bounds(x,y,w,18).build()); }
    @Override protected void init() {
        uiScale=Math.max(0.2f,Math.min(1f,Math.min((height-12f)/panelHeight(),(width-12f)/panelWidth())));
        draggedInventory=ItemStack.EMPTY;inventoryDragging=false;
        int x=panelX()+8,y=panelY(),w=panelWidth()-16,c=controlsY();
        var typeButton=button(x,y+22,92,"type",b->minecraft.setScreen(new RecipeTypeScreen(this)));
        button(x+96,y+22,44,"numbers",b->minecraft.setScreen(new NumericFieldsScreen(this,document,()->{refresh();status=t("changed",gtMode()?"JS":"JSON");})));
        typeButton.setTooltip(Tooltip.create(t("type.name",document.type())));
        idBox=addRenderableWidget(new EditBox(font,x+144,y+22,w-144,18,t("recipe_id")));idBox.setMaxLength(200);idBox.setValue(recipeId);idBox.setResponder(s->recipeId=s);idBox.setTooltip(Tooltip.create(t("recipe_id")));
        button(x+w-82,y+40,82,"manage.open",b->minecraft.setScreen(new DatapackManagementScreen(this)));
        if(!sourceRecipeId.isEmpty()&&!gtMode())button(x+w-158,y+40,74,"manage.disable",b->confirmDisable());
        fieldButton=button(x,y+60,w-128,"field",b->cycleField());
        button(x+w-124,y+60,60,gtMode()?"gt.fields":"manual.open",b->openManualFields());
        button(x+w-60,y+60,60,"bind",b->bindSelected());
        valueBox=addRenderableWidget(new EditBox(font,x,c+22,w-53,18,t("value")));valueBox.setMaxLength(com.pureneko.vjrm.recipe.RecipeSource.MAX_JSON);valueBox.setValue(value);valueBox.setHint(t("value"));valueBox.setResponder(s->value=s);
        countBox=addRenderableWidget(new EditBox(font,x+w-49,c+22,49,18,t("amount")));countBox.setMaxLength(19);countBox.setValue(amount);countBox.setResponder(s->amount=s);
        int bw=(w-4)/2;
        button(x,c+44,bw,"apply",b->applyValue());
        button(x+bw+4,c+44,w-bw-4,gtMode()?"js":"json",b->openDraft());
        if(gtMode()){
            button(x,y+80,(w-4)/2,"gt.add_input",b->addGtField(false));
            button(x+(w-4)/2+4,y+80,(w-4)/2,"gt.add_output",b->addGtField(true));
        }
        overwriteButton=button(x,c+66,(w-4)/2,"overwrite.off",b->{overwrite=!overwrite;overwriteButton.setMessage(t(overwrite?"overwrite.on":"overwrite.off"));});overwriteButton.setMessage(t(overwrite?"overwrite.on":"overwrite.off"));
        packBox=addRenderableWidget(new DatapackNameBox(font,x+(w-4)/2+4,c+66,w-(w-4)/2-4,18));
        packBox.setMaxLength(64);packBox.setValue(targetPack);packBox.setHint(t("manage.name"));packBox.setResponder(s->{targetPack=s;packBox.changed();});packBox.setTooltip(Tooltip.create(t("manage.name")));packBox.visible=!gtMode();
        serverButton=button(x,c+88,(w-4)/2,gtMode()?"gt.export.server":"export.server",b->export(false));clientButton=button(x+(w-4)/2+4,c+88,(w-4)/2,gtMode()?"gt.export.client":"export.client",b->export(true));
        conditions = new CreateConditionPanel(x + w - CreateConditionPanel.WIDTH, y + 88,
                this::addRenderableWidget, this::applyCondition);
        craftingButton = button(x + w - 80, y + 136, 80, "crafting.shaped", b -> toggleCrafting());
        craftingButton.setTooltip(Tooltip.create(t("crafting.toggle")));
        refresh();RecipePreview.hooks().initialized(this);
        if(!gtMode())loadPackSuggestions();
    }
    private void loadPackSuggestions(){
        int epoch=++packSuggestionEpoch;
        try{for(var pack:DatapackManagementClient.local().packs())packBox.addName(pack.name(),false);}
        catch(Exception ex){packBox.setTooltip(Tooltip.create(t("manage.completion_local_error")));}
        if(DatapackManagementClient.available())loadWorldPackSuggestions(0,epoch);
    }
    private void loadWorldPackSuggestions(int offset,int epoch){
        DatapackManagementClient.request(this,true,"packs","",Integer.toString(offset),"","",false,response->{
            if(epoch!=packSuggestionEpoch)return;
            if(!response.success()){
                packBox.setTooltip(Tooltip.create(t("manage.completion_world_error",DatapackManagementClient.error(response.detail()))));return;
            }
            var page=JsonParser.parseString(response.json()).getAsJsonObject();
            for(var item:page.getAsJsonArray("items"))packBox.addName(item.getAsJsonObject().get("name").getAsString(),true);
            int next=page.get("next").getAsInt();if(next>=0)loadWorldPackSuggestions(next,epoch);
        });
    }
    private boolean validTargetPack(){
        if(!com.pureneko.vjrm.export.ManagedDatapacks.validName(targetPack)){
            status=t(targetPack.isBlank()?"manage.name_required":"manage.invalid_name");
            setFocused(packBox);packBox.setFocused(true);return false;
        }
        return true;
    }
    private void confirmDisable(){
        if(disabling||sourceRecipeId.isEmpty()||!validTargetPack())return;
        String pack=targetPack,id=sourceRecipeId;packBox.dismiss();
        minecraft.setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(ok->{
            minecraft.setScreen(this);if(ok)disableRecipe(pack,id,false);
        },t("manage.disable_question"),t("manage.disable_details",id,pack).copy().append("\n\n").append(t("manage.disable_confirm"))));
    }
    private void disableRecipe(String pack,String id,boolean move){
        disabling=true;status=t("manage.loading");
        DatapackManagementClient.request(this,true,move?"disable_move":"disable",pack,"",id,"",true,response->{
            disabling=false;
            if(!response.success()){
                if(response.detail().equals("conflict")){
                    String owner=JsonParser.parseString(response.json()).getAsJsonObject().get("pack").getAsString();
                    minecraft.setScreen(new DatapackConflictScreen(this,owner,()->disableRecipe(owner,id,false),()->disableRecipe(pack,id,true)));
                }else status=t("error.invalid",DatapackManagementClient.error(response.detail()));
                return;
            }
            var data=JsonParser.parseString(response.json()).getAsJsonObject();
            status=t(data.has("priority")&&!data.get("priority").getAsBoolean()?"manage.priority_failed":"manage.reload_hint");
        });
    }
    private List<Slot> drawSlots() {
        if(layout==null)return List.of();
        return layout.getRecipeSlotsView().getSlotViews();
    }
    private void applyCondition(CreateConditions.Condition condition, String choice) {
        var before = document.json();
        try {
            var candidate = CreateConditions.change(before, condition, choice);
            // Validate the whole draft before touching the live document or its manual field bindings.
            new RecipeDocument(candidate).decode(minecraft.level.registryAccess());
            document.replace(candidate);
            refresh();
            if (layout == null) {
                var error = status;
                document.replace(before);
                refresh();
                status = error;
            } else status = t("changed", "JSON");
        } catch (RuntimeException ex) {
            if (!document.json().equals(before)) {
                document.replace(before);
                refresh();
            }
            status = t("error.invalid", ex.getMessage());
        }
    }
    private void toggleCrafting() {
        if (craftingSlots.isEmpty()) return;
        var before = document.json();
        var previousPositions = List.copyOf(shapelessPositions);
        try {
            var grid = new CraftingGrid(before, shapelessPositions);
            var candidate = grid.switched(document);
            new RecipeDocument(candidate).decode(minecraft.level.registryAccess());
            document.replace(candidate);
            shapelessPositions.clear();
            if (document.type().equals(CraftingGrid.SHAPELESS)) shapelessPositions.addAll(grid.positions());
            resetSelection();
            refresh();
            if (layout == null || craftingSlots.isEmpty()) throw new IllegalArgumentException("vjrm.error.layout");
            status = t("changed", craftingButton.getMessage());
        } catch (RuntimeException ex) {
            if (!document.json().equals(before)) {
                document.replace(before);
                shapelessPositions.clear();
                shapelessPositions.addAll(previousPositions);
                refresh();
            }
            status = t("error.invalid", ex.getMessage());
        }
    }
    private void refresh() {
        restoreProfileFields();
        conditions.update(document.type().startsWith("create:") ? CreateConditions.read(document.json()) : List.of());
        int selectedCell = craftingCell(selectedSlot);
        craftingSlots = List.of();
        String path=selected==null?null:selected.label();fields=document.fields();selected=fields.stream().filter(f->f.label().equals(path)).findFirst().orElse(fields.isEmpty()?null:fields.getFirst());
        layout=null;bindings.clear();repeatedBindings.clear();clearedSourceSlots.clear();selectedSlot=null;
        try {if(minecraft.level!=null){
            Recipe<?> recipe=GtRecipeSupport.freshPreview(document.decode(minecraft.level.registryAccess()));layout=RecipePreview.layout(recipe,RecipePreview.proxy(preferred,document.type())?null:preferred,document).orElse(null);usingSourceLayout=false;
            showConditionHint = conditions.visible() && layout == null;
            if(layout==null&&preferred!=null&&sourceDisplay!=null){layout=RecipePreview.sourceLayout(preferred,sourceDisplay).orElse(null);usingSourceLayout=layout!=null;}
            if(layout==null){layout=RecipePreview.fallbackLayout(recipe,preferred,document).orElse(null);usingSourceLayout=false;}
            if(layout==null)status=t("error.layout");else{
                if (!usingSourceLayout && (document.type().equals(CraftingGrid.SHAPED) || document.type().equals(CraftingGrid.SHAPELESS))
                        && layout.getRecipeCategory().getRecipeType().getUid().toString().equals("minecraft:crafting")) {
                    var inputs = drawSlots().stream().filter(slot -> slot.getRole() == Role.INPUT)
                            .sorted(Comparator.comparingInt((Slot slot) -> slot.getRect().getY())
                                    .thenComparingInt(slot -> slot.getRect().getX())).toList();
                    if (inputs.size() == 9) craftingSlots = inputs;
                }
                var r=layout.getRect();int previewTop=panelY()+(gtMode()?104:84),space=Math.max(20,controlsY()+18-previewTop-(usingSourceLayout||showConditionHint?20:0));
                int sidebar = conditions.visible() ? CreateConditionPanel.WIDTH : craftingSlots.isEmpty() ? 0 : craftingButton.getWidth();
                int previewWidth = panelWidth() - (sidebar > 0 ? sidebar + 4 : 0);
                previewScale=Math.min(1f,Math.min((previewWidth-24f)/Math.max(1,r.getWidth()),space/(float)Math.max(1,r.getHeight())));
                previewX=panelX()+(previewWidth-Math.round(r.getWidth()*previewScale))/2;previewY=previewTop+(space-Math.round(r.getHeight()*previewScale))/2;layout.setPosition(0,0);restoreProfileBindings();buildBindings(recipe);
                if(usingSourceLayout)overrideSourceSlots();
            }
        }}catch(RuntimeException ex){layout=null;status=t("error.invalid",ex.getMessage());}
        if (layout == null) craftingSlots = List.of();
        craftingButton.visible = !craftingSlots.isEmpty();
        if (craftingButton.visible) {
            craftingButton.setMessage(t(document.type().equals(CraftingGrid.SHAPED) ? "crafting.shaped" : "crafting.shapeless"));
            if (selectedCell >= 0 && path != null) {
                var slot = craftingSlots.get(selectedCell);
                var bound = bindings.get(slot);
                if (bound != null && bound.label().equals(path)) {
                    selectedSlot = slot;
                    selected = bound;
                }
            }
        }
        if(profileError!=null)status=profileError;
        updateField();if(clientButton!=null)clientButton.active=layout!=null;
        if(serverButton!=null)serverButton.active=layout!=null && minecraft.getConnection()!=null && minecraft.getConnection().hasChannel(RecipeNetwork.ExportRequest.TYPE);
    }
    private void buildBindings(Recipe<?> recipe) {
        var slots=drawSlots();var ins=slots.stream().filter(s->s.getRole()==Role.INPUT).toList();
        boolean vanillaGrid=layout.getRecipeCategory().getRecipeType().getUid().toString().equals("minecraft:crafting");
        boolean mechanical=layout.getRecipeCategory().getRecipeType().getUid().toString().equals("create:mechanical_crafting");
        if (!craftingSlots.isEmpty()) {
            bindCraftingGrid();
        } else if(recipe instanceof ShapedRecipe && (vanillaGrid && ins.size()==9 || mechanical) && document.json().has("key")){
            var rows=document.json().getAsJsonArray("pattern");int minX=Integer.MAX_VALUE,minY=Integer.MAX_VALUE,maxX=-1,maxY=-1;
            for(int y=0;y<rows.size();y++)for(int x=0;x<rows.get(y).getAsString().length();x++)if(rows.get(y).getAsString().charAt(x)!=' '){minX=Math.min(minX,x);minY=Math.min(minY,y);maxX=Math.max(maxX,x);maxY=Math.max(maxY,y);}
            int rw=maxX-minX+1,rh=maxY-minY+1;
            for(int y=0;y<rh;y++)for(int x=0;x<rw;x++){
                char symbol=rows.get(y+minY).getAsString().charAt(x+minX);if(symbol==' ')continue;
                String path="key/"+symbol;Field f=fields.stream().filter(a->a.label().equals(path)).findFirst().orElse(null);
                if(f!=null){int index=mechanical?y*rw+x:craftingIndex(y*rw+x,rw,rh);if(index<ins.size())bindings.put(ins.get(index),f);}
            }
        }else if(recipe instanceof ShapelessRecipe && vanillaGrid && ins.size()==9){
            var inputs=fields.stream().filter(f->f.label().startsWith("ingredients/")).toList();int size=inputs.size()>4?3:inputs.size()>1?2:1;
            for(int i=0;i<inputs.size();i++)bindings.put(ins.get(craftingIndex(i,size,size)),inputs.get(i));
        }
        if(document.type().equals("create:sequenced_assembly") && layout.getRecipeCategory().getRecipeType().getUid().toString().equals("create:sequenced_assembly")){
            var visible=new ArrayList<Field>();findField("ingredient").ifPresent(visible::add);
            var steps=document.json().getAsJsonArray("sequence");
            for(int step=0;step<steps.size();step++){
                String type=steps.get(step).getAsJsonObject().get("type").getAsString(),prefix="sequence/"+step+"/ingredients/";
                if(type.equals("create:deploying"))findField(prefix+"1").ifPresent(visible::add);
                else if(type.equals("create:filling"))fields.stream().filter(f->f.fluid()&&f.label().startsWith(prefix)).findFirst().ifPresent(visible::add);
            }
            if(visible.size()==ins.size())for(int i=0;i<ins.size();i++)bindings.put(ins.get(i),visible.get(i));
            slots.stream().filter(slot->slot.getRole()==Role.OUTPUT).findFirst().ifPresent(slot->findField("results/0").ifPresent(f->bindings.put(slot,f)));
        }
        bindCreateProcessing(slots);
        var matching=usingSourceLayout?sourceDocument:document;
        var matchFields=usingSourceLayout?sourceDocument.fields():fields;
        for(int i=0;i<slots.size();i++){
            var s=slots.get(i);String explicit=manualBindings.get(i);
            if(explicit!=null){repeatedBindings.remove(explicit);fields.stream().filter(f->f.label().equals(explicit)).findFirst().ifPresent(f->bindings.put(s,f));continue;}
            if(s.fieldPath()!=null){if(s.fieldPath().startsWith("$crafting/"))bindings.put(s,new Field(List.of("$crafting",s.fieldPath().substring(10)),false,false));else findField(s.fieldPath()).ifPresent(f->bindings.put(s,f));continue;}
            if(bindings.containsKey(s)||s.getRole()==Role.CATALYST||s.getRole()==Role.RENDER_ONLY)continue;
            if(usingSourceLayout&&sourceBindings.containsKey(i)){
                findField(sourceBindings.get(i).label()).ifPresent(f->bindings.put(s,f));continue;
            }
            boolean output=s.getRole()==Role.OUTPUT;
            var candidates=matchFields.stream().filter(f->f.output()==output && s.getAllIngredients().anyMatch(v->matching.matches(f,v.getIngredient(),minecraft.level.registryAccess()))).toList();
            if(candidates.size()==1){
                var field=candidates.getFirst();
                if(usingSourceLayout)sourceBindings.put(i,field);
                findField(field.label()).ifPresent(f->bindings.put(s,f));
            }
            else if(!output && !usingSourceLayout && Set.of("create:mixing","create:compacting").contains(document.type())){
                // Basin pages combine equal item ingredients into a single counted slot.
                var grouped=candidates.stream().filter(f->!f.fluid()&&f.path().size()==2&&f.path().getFirst().equals("ingredients")).toList();
                if(grouped.size()>1 && grouped.size()==candidates.size() && grouped.stream().allMatch(f->document.get(f).equals(document.get(grouped.getFirst())))){
                    bindings.put(s,grouped.getFirst());repeatedBindings.put(grouped.getFirst().label(),grouped);
                }
            }
        }
        if(vanillaGrid && (recipe instanceof ShapedRecipe || recipe instanceof ShapelessRecipe) && ins.size()==9) {
            for(int i=0;i<ins.size();i++)if(ins.get(i).isEmpty()&&ins.get(i).fieldPath()==null&&!bindings.containsKey(ins.get(i)))bindings.put(ins.get(i),new Field(List.of("$crafting",Integer.toString(i)),false,false));
        }
        if(usingSourceLayout){
            // A removed ingredient can leave metadata such as count behind. Clear only slots
            // that lost a known input binding, preserving unrelated viewer decorations.
            for(int i=0;i<slots.size();i++){
                var slot=slots.get(i);
                if(slot.getRole()!=Role.INPUT)continue;
                var current=bindings.get(slot);
                if(current!=null){sourceBindings.put(i,current);continue;}
                var previous=sourceBindings.get(i);
                if(previous==null||previous.output()||previous.raw()||previous.path().getFirst().equals("$crafting"))continue;
                clearedSourceSlots.add(slot);
            }
        }
    }
    private void bindCraftingGrid() {
        var json = document.json();
        if (document.type().equals(CraftingGrid.SHAPELESS)) {
            int count = json.getAsJsonArray("ingredients").size();
            if (shapelessPositions.size() != count) {
                shapelessPositions.clear();
                for (int i = 0; i < count; i++) shapelessPositions.add(i);
            }
        }
        var grid = new CraftingGrid(json, shapelessPositions);
        for (int i = 0; i < craftingSlots.size(); i++) {
            Field input = grid.input(i);
            var values = input.path().getFirst().equals("$crafting") ? List.of() :
                    document.values(input, minecraft.level.registryAccess());
            craftingSlots.get(i).setCraftingInput(input.label(), values);
            bindings.put(craftingSlots.get(i), input);
        }
    }
    private void bindCreateProcessing(List<Slot> slots){
        if(usingSourceLayout || !Set.of("create:mixing","create:compacting","create:crushing","create:milling","create:pressing","create:cutting","create:splashing","create:haunting","create:filling","create:emptying","create:deploying","create:item_application","create:sandpaper_polishing").contains(document.type()))return;
        boolean basin=Set.of("create:mixing","create:compacting").contains(document.type());
        for(boolean output:new boolean[]{false,true})for(boolean fluid:new boolean[]{false,true}){
            var role=output?Role.OUTPUT:Role.INPUT;
            var typedSlots=slots.stream().filter(slot->slot.getRole()==role && slot.getAllIngredients().anyMatch(v->fluid?v.getIngredient() instanceof FluidStack:v.getIngredient() instanceof ItemStack)).toList();
            var members=fields.stream().filter(f->f.output()==output&&f.fluid()==fluid && f.path().getFirst().equals(output?"results":"ingredients")).toList();
            var groups=new ArrayList<List<Field>>();
            for(var f:members){
                if(basin&&!output&&!fluid){
                    var group=groups.stream().filter(g->document.get(g.getFirst()).equals(document.get(f))).findFirst();
                    if(group.isPresent()){group.get().add(f);continue;}
                }
                var group=new ArrayList<Field>();group.add(f);groups.add(group);
            }
            // Refuse unknown structures rather than assigning a slot to the wrong JSON field.
            if(typedSlots.size()!=groups.size())continue;
            for(int i=0;i<groups.size();i++){
                var group=groups.get(i);bindings.put(typedSlots.get(i),group.getFirst());
                if(basin&&!output&&!fluid)repeatedBindings.put(group.getFirst().label(),List.copyOf(group));
            }
        }
    }
    private Optional<Field> findField(String path){return fields.stream().filter(f->f.label().equals(path)).findFirst();}
    public boolean proxyRecipe(){return RecipePreview.proxy(preferred,document.type());}
    public Component sourceDescription(){return t(proxyRecipe()?"proxy_source":"source_type",RecipePreview.typeLabel(document.type(),proxyRecipe()?null:preferred!=null?preferred:layout==null?null:layout.getRecipeCategory()),preferred==null?"":RecipePreview.typeLabel(preferred.getRecipeType().getUid().toString(),preferred));}
    private void overrideSourceSlots(){
        for(var slot:clearedSourceSlots)slot.override(List.of());
        for(var entry:bindings.entrySet()){
            try{var values=document.values(entry.getValue(),minecraft.level.registryAccess());if(!values.isEmpty())entry.getKey().override(values);}catch(RuntimeException ignored){ }
        }
    }
    private static int craftingIndex(int i,int w,int h){if(w==1)return h==1?4:i*3+1;if(h==1)return i+3;if(w==2)return i+(i>1?1:0)+(i>3?1:0);return h==2?i+3:i;}
    private void cycleField(){if(!fields.isEmpty()){selected=fields.get((fields.indexOf(selected)+1)%fields.size());updateField();}}
    private void openManualFields(){
        int index=selectedSlot==null?-1:drawSlots().indexOf(selectedSlot);
        Field initial=selectedSlot==null?selected:bindings.get(selectedSlot);
        minecraft.setScreen(new ManualFieldScreen(this,document,initial,field->{
            new RecipeDocument(document.json()).addManualField(field);
            saveProfile(store->{if(index>=0&&layout!=null)store.putFieldAndBind(document.type(),field,profileLayout(),index);else store.putField(document.type(),field);});
            document.addManualField(field);selected=field;
            if(index>=0)manualBindings.put(index,field.label());
            status=t("manual.added","/"+field.label());
        },path->{
            saveProfile(store->store.removeField(document.type(),path));
            document.removeManualField(path);
            manualBindings.values().removeIf(label->label.equals(com.pureneko.vjrm.recipe.JsonFieldPaths.label(path)));
            sourceBindings.values().removeIf(field->field.path().equals(path));
            selected=null;status=t("manual.removed");
        },this::resetProfile));
    }
    private void updateField(){
        if(fieldButton!=null){fieldButton.setMessage(selected==null?t("field"):Component.literal(font.plainSubstrByWidth(selected.label(),fieldButton.getWidth()-10)));fieldButton.setTooltip(selected==null?null:Tooltip.create(Component.literal("/"+selected.label())));}
        if(countBox!=null)countBox.active=selected==null||!selected.raw();
        if(selected!=null&&selected.raw()&&valueBox!=null)valueBox.setValue(document.get(selected).toString());
    }
    @SuppressWarnings("removal") private Rect2i screenRect(Slot slot){var r=slot.getRect();return new Rect2i(previewX+Math.round(r.getX()*previewScale),previewY+Math.round(r.getY()*previewScale),Math.max(1,Math.round(r.getWidth()*previewScale)),Math.max(1,Math.round(r.getHeight()*previewScale)));}
    public List<DropTarget> dropTargets(Object ingredient){
        List<DropTarget> out=new ArrayList<>();for(var e:bindings.entrySet())if(accepts(e.getValue(),ingredient))out.add(new DropTarget(physical(screenRect(e.getKey())),e.getValue(),e.getKey()));
        if(selected!=null && accepts(selected,ingredient))out.add(new DropTarget(physical(new Rect2i(panelX()+8,controlsY()+22,panelWidth()-69,18)),selected,selectedSlot));return out;
    }
    private Rect2i physical(Rect2i r){return new Rect2i(Math.round(r.getX()*uiScale),Math.round(r.getY()*uiScale),Math.max(1,Math.round(r.getWidth()*uiScale)),Math.max(1,Math.round(r.getHeight()*uiScale)));}
    private boolean accepts(Field f,Object ingredient){return !f.raw()&&(!f.chemical().isEmpty()?ChemicalSupport.isStack(ingredient)&&f.chemical().equals(ChemicalSupport.stackKind(ingredient)):f.fluid()?ingredient instanceof FluidStack:ingredient instanceof ItemStack);}
    private int craftingCell(Slot slot) { return slot == null ? -1 : craftingSlots.indexOf(slot); }
    public void accept(DropTarget target, Object ingredient) {
        accept(target.field(), ingredient, false, target.slot());
    }
    public void accept(Field field,Object ingredient){accept(field,ingredient,false,selectedSlot);}
    private void accept(Field field,Object ingredient,boolean editQuantity,Slot slot){
        try{long n=editQuantity?Long.parseLong(amount):field.path().getFirst().equals("$crafting")?1:!field.chemical().isEmpty()?document.chemicalAmount(field):document.quantity(field);if(n<1)throw new IllegalArgumentException("vjrm.error.amount");var old=document.json();
            try{
                int added = -1;
                if (field.path().getFirst().equals("$crafting") && ingredient instanceof ItemStack item) {
                    added = Integer.parseInt(field.path().getLast());
                    field = document.addCraftingInput(added, item, minecraft.level.registryAccess());
                    manualBindings.clear();
                }
                else if(repeatedBindings.containsKey(field.label())){var group=repeatedBindings.get(field.label());document.acceptRepeated(group,ingredient,editQuantity?Math.toIntExact(n):group.size(),minecraft.level.registryAccess());manualBindings.clear();}
                else {
                    field = document.isolateCraftingInput(craftingCell(slot), field);
                    document.accept(field,ingredient,n,minecraft.level.registryAccess());
                }
                document.decode(minecraft.level.registryAccess());
                if (added >= 0 && document.type().equals(CraftingGrid.SHAPELESS)) shapelessPositions.add(added);
            }catch(RuntimeException ex){document.replace(old);throw ex;}
            selected=field;selectedSlot=slot;refresh();status=t("changed",field.label());
        }catch(RuntimeException ex){status=t("error.invalid",ex.getMessage());}
    }
    private void applyValue(){
        if(selected==null)return;
        if(selected.raw()){
            var before=document.json();
            try{document.set(selected,JsonSyntax.parseElement(value));document.decode(minecraft.level.registryAccess());refresh();status=t("changed",selected.label());}
            catch(RuntimeException ex){document.replace(before);status=t("error.invalid",ex.getMessage());}
            return;
        }
        try{if(!selected.chemical().isEmpty()){
            if(value.startsWith("#")){var before=document.json();try{document.chemicalTag(selected,value.substring(1),Long.parseLong(amount));document.decode(minecraft.level.registryAccess());}catch(RuntimeException ex){document.replace(before);throw ex;}refresh();status=t("changed",selected.label());}
            else accept(selected,ChemicalSupport.fromId(value,1,selected.chemical(),minecraft.level.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE)),true,selectedSlot);
        }else if(value.startsWith("#")){
            var before = document.json();
            try {
                int n = Integer.parseInt(amount);
                if (n < 1) throw new IllegalArgumentException("vjrm.error.amount");
                String tag = value.substring(1);
                int added = -1;
                var field = document.isolateCraftingInput(craftingCell(selectedSlot), selected);
                if (field.path().getFirst().equals("$crafting")) {
                    added = Integer.parseInt(field.path().getLast());
                    field = document.addCraftingTag(added, tag);
                } else if (repeatedBindings.containsKey(field.label())) {
                    document.tagRepeated(repeatedBindings.get(field.label()), tag, n);
                    manualBindings.clear();
                } else document.tag(field, tag, n);
                document.decode(minecraft.level.registryAccess());
                if (added >= 0 && document.type().equals(CraftingGrid.SHAPELESS)) shapelessPositions.add(added);
                selected = field;
            } catch (RuntimeException ex) {document.replace(before);throw ex;}
            refresh();status=t("changed",selected.label());
        }
            else{var id=ResourceLocation.parse(value);if(selected.fluid()){
                if(!net.minecraft.core.registries.BuiltInRegistries.FLUID.containsKey(id))throw new IllegalArgumentException(value);accept(selected,new FluidStack(net.minecraft.core.registries.BuiltInRegistries.FLUID.get(id),1),true,selectedSlot);
            }else{
                if(!net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(id))throw new IllegalArgumentException(value);
                var current=selected.path().getFirst().equals("$crafting") ? List.of() : document.values(selected,minecraft.level.registryAccess());
                if(current.size()==1&&current.getFirst() instanceof ItemStack previous&&net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(previous.getItem()).equals(id)){
                    var before=document.json();
                    try{
                        int count=Integer.parseInt(amount);
                        var field = document.isolateCraftingInput(craftingCell(selectedSlot), selected);
                        if(repeatedBindings.containsKey(field.label())){document.setRepeatedQuantity(repeatedBindings.get(field.label()),count);manualBindings.clear();}
                        else document.setQuantity(field,count);
                        document.decode(minecraft.level.registryAccess());
                        selected = field;
                    }catch(RuntimeException ex){document.replace(before);throw ex;}
                    refresh();status=t("changed",selected.label());
                }else accept(selected,new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(id)),true,selectedSlot);
            }}
        }catch(RuntimeException ex){status=t("error.invalid",ex.getMessage());}
    }
    private void reject(Component reason,double x,double y){
        status=reason;clickReason=reason;reasonX=(int)x;reasonY=(int)y;
        reasonUntil=net.minecraft.Util.getMillis()+3500;
        minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.VILLAGER_NO,1f));
    }
    private void remove(double x,double y){
        if(selected==null||selectedSlot==null)return;
        var role=selectedSlot.getRole();
        if(role==Role.CATALYST||role==Role.RENDER_ONLY){reject(t(role==Role.CATALYST?"error.catalyst":"error.display_slot"),x,y);return;}
        if(selected.path().getFirst().equals("$crafting")){reject(t("error.empty_slot"),x,y);return;}
        if(!gtMode()){
            if(role==Role.OUTPUT||selected.output()){reject(t("error.output_required"),x,y);return;}
            // A mod may show one list of alternatives across several distinct slots.
            boolean knownInput=selected.path().size()==2&&Set.of("key","ingredients").contains(selected.path().getFirst());
            if(selected.raw()||!knownInput&&(selectedSlot.getDisplayedIngredient().isEmpty()||Collections.frequency(bindings.values(),selected)>1)){
                reject(t("error.required"),x,y);return;
            }
        }
        if(!gtMode()&&document.manualFields().contains(selected)){
            try{
                if(document.values(selected,minecraft.level.registryAccess()).isEmpty()){reject(t("error.required"),x,y);return;}
            }catch(RuntimeException ex){reject(t("error.required"),x,y);return;}
        }
        var old=document.json();
        try{
            var input = document.isolateCraftingInput(craftingCell(selectedSlot), selected);
            var group=new ArrayList<>(repeatedBindings.getOrDefault(input.label(),List.of(input)));Collections.reverse(group);
            for(var f:group)document.remove(f);
            try{document.decode(minecraft.level.registryAccess());}catch(RuntimeException ex){document.replace(old);reject(t("error.last_input",ex.getMessage()),x,y);return;}
            if (!craftingSlots.isEmpty() && document.type().equals(CraftingGrid.SHAPELESS) && input.path().getFirst().equals("ingredients") && input.path().size()==2)
                shapelessPositions.remove(Integer.parseInt(input.path().getLast()));
            resetSelection();refresh();status=t("changed",gtMode()?"JS":"JSON");
        }catch(RuntimeException ex){document.replace(old);reject(t("error.invalid",ex.getMessage()),x,y);}
    }
    private void resetSelection(){
        selected=null;selectedSlot=null;manualBindings.clear();clickReason=null;
        valueBox.setValue("");countBox.setValue("1");
    }
    private boolean gtMode(){return GtRecipeSupport.isDocument(document.json());}
    private String script(){
        String id=GtRecipeScript.fullId(recipeId,document.type());
        if(scriptText!=null)try{var draft=GtRecipeScript.parse(scriptText);if(draft.id().equals(id)&&draft.json().equals(document.json()))return scriptText;}catch(RuntimeException ignored){}
        return GtRecipeScript.generate(document.json(),id);
    }
    private void openDraft(){
        if(gtMode())minecraft.setScreen(new JsDraftScreen(this,script(),draft->{
            boolean changed=!document.type().equals(draft.json().get("type").getAsString());document.replace(draft.json());recipeId=draft.id();scriptText=draft.text();selected=null;manualBindings.clear();sourceBindings.clear();
            if(changed){preferred=null;sourceDisplay=null;sourceDocument=new RecipeDocument(draft.json());}
        }));
        else minecraft.setScreen(new JsonDraftScreen(this,document.json(),json->{
            boolean changed=!document.type().equals(json.get("type").getAsString());
            if (!changed && document.type().equals(CraftingGrid.SHAPELESS)) {
                var positions = CraftingGrid.remap(document.json().getAsJsonArray("ingredients"),
                        json.getAsJsonArray("ingredients"), shapelessPositions);
                shapelessPositions.clear();
                shapelessPositions.addAll(positions);
            }
            document.replace(json);resetSelection();status=t("changed","JSON");
            if(changed){shapelessPositions.clear();preferred=null;sourceDisplay=null;sourceBindings.clear();sourceDocument=new RecipeDocument(json);}
        }));
    }
    private void addGtField(boolean output){
        minecraft.setScreen(new GtContentScreen(this,output,selected!=null&&selected.fluid(),value,amount,addition->{
            var before=document.json();
            try{
                var field=document.addGtContent(output,addition.fluid(),addition.perTick(),addition.value(),addition.amount(),minecraft.level.registryAccess());
                document.decode(minecraft.level.registryAccess());manualBindings.clear();sourceBindings.clear();selected=field;value=addition.value().isBlank()?(addition.fluid()?"minecraft:water":"minecraft:stone"):addition.value();amount=addition.amount();status=t("changed",field.label());
            }catch(RuntimeException ex){document.replace(before);throw ex;}
        }));
    }
    private void export(boolean client){
        try{if(layout==null)throw new IllegalStateException("vjrm.error.layout");var id=ResourceLocation.parse(recipeId);document.decode(minecraft.level.registryAccess());var json=document.json();
            if(gtMode()){
                if(!GtRecipeSupport.kubeLoaded())throw new IllegalArgumentException("vjrm.gt.kube_required");
                String script=script();var draft=GtRecipeScript.parse(script);id=ResourceLocation.parse(draft.id());
                if(client){var file=ScriptExporter.export(minecraft.gameDirectory.toPath(),id.getNamespace(),id.getPath(),script,overwrite);status=t("exported",file.toString());}
                else{var envelope=new com.google.gson.JsonObject();envelope.addProperty("vjrm:script",script);if(envelope.toString().length()>24000)throw new IllegalArgumentException("vjrm.error.size");PacketDistributor.sendToServer(new RecipeNetwork.ExportRequest(id.toString(),envelope.toString(),overwrite));status=t("sending");}
                return;
            }
            exportManaged(client,false);
        }catch(Exception ex){status=t("error.invalid",ex.getMessage());}
    }
    private void exportManaged(boolean client,boolean move){
        if(!validTargetPack())return;
        packBox.dismiss();
        String id=recipeId,pack=targetPack,json=document.json().toString();
        if(!client&&(json.length()>24000||json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>24000)){status=t("error.size");return;}
        DatapackManagementClient.request(this,!client,move?"save_move":"save",pack,"",id,json,overwrite,response->{
            if(!response.success()){
                if(response.detail().equals("conflict")){
                    String owner=JsonParser.parseString(response.json()).getAsJsonObject().get("pack").getAsString();
                    minecraft.setScreen(new DatapackConflictScreen(this,owner,()->{targetPack=owner;overwrite=true;exportManaged(client,false);},()->{overwrite=true;exportManaged(client,true);}));
                }else status=t("error.invalid",DatapackManagementClient.error(response.detail()));
                return;
            }
            var result=JsonParser.parseString(response.json()).getAsJsonObject();
            status=t(result.has("priority")&&!result.get("priority").getAsBoolean()?"manage.priority_failed":"exported",pack+" / "+id);
        });
    }
    public void exportResult(boolean success,String detail){status=t(success?"exported":"error.invalid",detail.equals("permission")||detail.equals("rate")?t("result."+detail):detail);}
    @Override public boolean mouseClicked(double x,double y,int button){
        if(conditions!=null&&conditions.popupClick(x/uiScale,y/uiScale,button))return true;
        if(packBox!=null&&packBox.popupClick(x/uiScale,y/uiScale,button))return true;
        if(RecipePreview.hooks().mouseClicked(x,y,button))return true;
        x/=uiScale;y/=uiScale;
        if(button==0&&minecraft.player!=null){
            int slot=inventorySlot(x,y);
            if(slot>=0){draggedInventory=minecraft.player.getInventory().getItem(slot).copy();dragStartX=x;dragStartY=y;inventoryDragging=false;return true;}
        }
        if(layout!=null)for(var slot:drawSlots())if(screenRect(slot).contains((int)x,(int)y)){
            selectedSlot=slot;if(bindings.containsKey(slot)){selected=bindings.get(slot);updateField();if(!selected.raw())slot.getDisplayedIngredient().ifPresent(i->{Object v=i.getIngredient();if(v instanceof ItemStack s){valueBox.setValue(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(s.getItem()).toString());countBox.setValue(Integer.toString(s.getCount()));}else if(v instanceof FluidStack f){valueBox.setValue(net.minecraft.core.registries.BuiltInRegistries.FLUID.getKey(f.getFluid()).toString());countBox.setValue(Integer.toString(f.getAmount()));}else if(ChemicalSupport.isStack(v)){valueBox.setValue(ChemicalSupport.id(v));countBox.setValue(Long.toString(document.chemicalAmount(selected)));}});if(button==1)remove(x,y);else status=t("selected",selected.label());}else {Component reason=t(slot.getRole()==Role.CATALYST?"error.catalyst":slot.getRole()==Role.RENDER_ONLY?"error.display_slot":"unbound");if(button==1)reject(reason,x,y);else status=reason;}return true;
        }return super.mouseClicked(x,y,button);
    }
    private Rect2i inventoryRect(int index){
        int col=index%9,row=index<9?3:index/9-1;
        return new Rect2i(panelX()+(panelWidth()-162)/2+col*18,controlsY()+128+row*18+(row==3?4:0),18,18);
    }
    private int inventorySlot(double x,double y){for(int i=0;i<36;i++)if(inventoryRect(i).contains((int)x,(int)y))return i;return -1;}
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(RecipePreview.hooks().mouseDragged(x,y,button,dx,dy))return true;
        if(button==0&&!draggedInventory.isEmpty()){
            if(Math.hypot(x/uiScale-dragStartX,y/uiScale-dragStartY)>2)inventoryDragging=true;
            return true;
        }
        return super.mouseDragged(x/uiScale,y/uiScale,button,dx/uiScale,dy/uiScale);
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(RecipePreview.hooks().mouseReleased(x,y,button))return true;
        if(button==0&&!draggedInventory.isEmpty()){
            var stack=draggedInventory;draggedInventory=ItemStack.EMPTY;
            if(inventoryDragging)for(var target:dropTargets(stack))if(target.area().contains((int)x,(int)y)){accept(target,stack);break;}
            inventoryDragging=false;return true;
        }
        return super.mouseReleased(x/uiScale,y/uiScale,button);
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){return packBox!=null&&packBox.popupScroll(x/uiScale,y/uiScale,dy)||RecipePreview.hooks().mouseScrolled(x,y,dx,dy)||super.mouseScrolled(x/uiScale,y/uiScale,dx,dy);}
    @Override public boolean keyPressed(int key,int scan,int modifiers){return conditions!=null&&conditions.popupKey(key)||packBox!=null&&packBox.popupKey(key)||RecipePreview.hooks().keyPressed(key,scan,modifiers)||super.keyPressed(key,scan,modifiers);}
    @Override public boolean charTyped(char character,int modifiers){return RecipePreview.hooks().charTyped(character,modifiers)||super.charTyped(character,modifiers);}
    @Override public void tick(){if(!RecipePreview.available()){layout=null;bindings.clear();}else if(layout!=null){layout.tick();if(usingSourceLayout)overrideSourceSlots();}}
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){minecraft.setScreen(parent);}
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float pt){g.fill(panelX(),panelY(),panelX()+panelWidth(),panelY()+panelHeight(),0xF01B2029);}
    @Override public void render(GuiGraphics g,int mx,int my,float pt){
        int physicalX=mx,physicalY=my;RecipePreview.hooks().background(g,mx,my,pt);
        if(!RecipePreview.available()){layout=null;bindings.clear();}
        mx=(int)(mx/uiScale);my=(int)(my/uiScale);
        g.pose().pushPose();g.pose().scale(uiScale,uiScale,1);
        // Screen.render draws the background. Call it once, before the JEI layout.
        super.render(g,mx,my,pt);g.drawString(font,title,panelX()+8,panelY()+7,0xFFFFFF);
        int descriptionWidth=sourceRecipeId.isEmpty()?panelWidth()-104:panelWidth()-184;
        g.drawString(font,font.plainSubstrByWidth(sourceDescription().getString(),descriptionWidth),panelX()+8,panelY()+45,proxyRecipe()?0xFFE3C483:0xFFCCCCCC);
        if(my>=panelY()+44&&my<panelY()+57&&mx>=panelX()&&mx<panelX()+panelWidth())g.renderTooltip(font,font.split(sourceDescription(),panelWidth()),mx,my);
        if(layout!=null){g.pose().pushPose();g.pose().translate(previewX,previewY,0);g.pose().scale(previewScale,previewScale,1);layout.drawRecipe(g,(int)((mx-previewX)/previewScale),(int)((my-previewY)/previewScale));g.pose().popPose();
            for(var s:drawSlots()){var r=screenRect(s);int color=s==selectedSlot?0xFFFFFF66:bindings.containsKey(s)?0xFF66AA88:0xFFCF9944;g.renderOutline(r.getX()-1,r.getY()-1,r.getWidth()+2,r.getHeight()+2,color);}
        }else g.drawWordWrap(font,t("error.layout"),panelX()+8,panelY()+48,panelWidth()-16,0xFFFFAA66);
        conditions.render(g,font,mx,my);
        if((usingSourceLayout||showConditionHint)&&layout!=null)g.drawString(font,t(showConditionHint?"create.original":"wrapper_preview"),panelX()+8,controlsY()+2,0xFFE3C483);
        g.drawString(font,t("inventory"),panelX()+8,controlsY()+114,0xFFFFFF);
        if(minecraft.player!=null)for(int i=0;i<36;i++){
            var r=inventoryRect(i);g.fill(r.getX(),r.getY(),r.getX()+18,r.getY()+18,0xFF0E1117);g.renderOutline(r.getX(),r.getY(),18,18,0xFF747C87);
            ItemStack stack=minecraft.player.getInventory().getItem(i);g.renderItem(stack,r.getX()+1,r.getY()+1);g.renderItemDecorations(font,stack,r.getX()+1,r.getY()+1);
            if(r.contains(mx,my))g.fill(r.getX()+1,r.getY()+1,r.getX()+17,r.getY()+17,0x50FFFFFF);
        }
        g.drawString(font,font.plainSubstrByWidth(status.getString(),panelWidth()-16),panelX()+8,panelY()+panelHeight()-13,0xFFFFFF);
        if(mx>=panelX() && mx<panelX()+panelWidth() && my>=panelY()+panelHeight()-17 && my<panelY()+panelHeight())g.renderTooltip(font,font.split(status,panelWidth()),mx,my);

        int hovered=inventorySlot(mx,my);
        if(hovered>=0&&minecraft.player!=null&&!inventoryDragging){var stack=minecraft.player.getInventory().getItem(hovered);if(!stack.isEmpty())g.renderTooltip(font,stack,mx,my);}
        if(inventoryDragging&&!draggedInventory.isEmpty()){
            g.pose().pushPose();g.pose().translate(0,0,300);g.renderItem(draggedInventory,mx-8,my-8);g.renderItemDecorations(font,draggedInventory,mx-8,my-8);g.pose().popPose();
        }
        if(clickReason!=null&&net.minecraft.Util.getMillis()<reasonUntil)g.renderTooltip(font,font.split(clickReason,Math.max(80,Math.min(280,(int)(width/uiScale)-24))),reasonX,reasonY);
        if(packBox!=null)packBox.renderPopup(g,mx,my,panelX()+4,panelX()+panelWidth()-4);
        g.pose().popPose();
        RecipePreview.hooks().overlay(g,physicalX,physicalY,pt);
        if(!conditions.showing()&&(packBox==null||!packBox.showing())&&!inventoryDragging&&layout!=null&&(clickReason==null||net.minecraft.Util.getMillis()>=reasonUntil)){
            for(var slot:drawSlots())if(screenRect(slot).contains(mx,my)){
                var lines=new ArrayList<Component>(slot.tooltip());
                var binding=bindings.get(slot);
                if(binding!=null)lines.add(t("bound",binding.label()).copy().withStyle(net.minecraft.ChatFormatting.GOLD));
                if(!lines.isEmpty())g.renderComponentTooltip(font,lines,physicalX,physicalY);
                break;
            }
        }
    }
}
