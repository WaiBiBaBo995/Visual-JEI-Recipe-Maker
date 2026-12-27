package com.pureneko.vjrm.recipe;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.neoforged.neoforge.fluids.FluidStack;
import java.util.*;

/** A lossless JSON draft. Only explicitly selected fields are replaced. */
public final class RecipeDocument {
    public record Field(List<String> path, boolean fluid, boolean output, String chemical, boolean raw) {
        public Field{path=List.copyOf(path);}
        public Field(List<String> path,boolean fluid,boolean output,String chemical){this(path,fluid,output,chemical,false);}
        public Field(List<String> path,boolean fluid,boolean output){this(path,fluid,output,"");}
        public boolean aspect(){return chemical.equals("aspect");}
        public String label() { return JsonFieldPaths.label(path); }
    }
    public static final List<String> TYPES = List.of("crafting_shaped", "crafting_shapeless", "smelting", "blasting", "smoking", "campfire_cooking", "stonecutting", "smithing_transform");
    private static final Set<String> SLOT_ARRAYS = Set.of("ingredients","inputs","item_inputs","fluid_inputs","additives","components","aspects","results","outputs");
    private JsonObject json;
    private final Map<List<String>,Field> manualFields=new LinkedHashMap<>();
    public RecipeDocument(JsonObject json) { this.json = json.deepCopy(); }
    public JsonObject json() { return json.deepCopy(); }
    public void replace(JsonObject json) {
        if(!Objects.equals(this.json.get("type"),json.get("type")))manualFields.clear();
        this.json=json.deepCopy();manualFields.keySet().removeIf(path->!JsonFieldPaths.exists(this.json,path));
    }
    public List<Field> manualFields(){return List.copyOf(manualFields.values());}
    public void addManualField(Field field){
        if(field.path().isEmpty()||field.path().equals(List.of("type"))||!Set.of("","gas","infuse_type","pigment","slurry","chemical","aspect").contains(field.chemical()))throw new IllegalArgumentException("vjrm.error.field_path");
        JsonFieldPaths.get(json,field.path());manualFields.put(field.path(),field);
    }
    public void removeManualField(List<String> path){manualFields.remove(path);}
    public record NumericField(List<String> path, String value) {
        public String label() { return String.join("/", path); }
    }
    /** Includes nested machine parameters and array entries without guessing a mod's schema. */
    public List<NumericField> numericFields() {
        var out=new ArrayList<NumericField>();scanNumbers(json,List.of(),out);return List.copyOf(out);
    }
    private static void scanNumbers(JsonElement node,List<String> path,List<NumericField> out) {
        if(node.isJsonPrimitive()&&(node.getAsJsonPrimitive().isNumber()||node.getAsJsonPrimitive().isString()&&!path.isEmpty()&&path.getLast().toLowerCase(Locale.ROOT).matches(".*(?:time|duration|mana|energy|power|cost|tick|chance|probability|heat|temperature|pressure|experience|amount|count|capacity|rate|speed|usage).*")&&node.getAsString().matches("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")))out.add(new NumericField(List.copyOf(path),node.getAsString()));
        else if(node.isJsonObject())for(var entry:node.getAsJsonObject().entrySet()){
            var next=new ArrayList<>(path);next.add(entry.getKey());scanNumbers(entry.getValue(),next,out);
        }else if(node.isJsonArray())for(int i=0;i<node.getAsJsonArray().size();i++){
            var next=new ArrayList<>(path);next.add(Integer.toString(i));scanNumbers(node.getAsJsonArray().get(i),next,out);
        }
    }
    public void setNumber(NumericField field,String value,HolderLookup.Provider registries) {
        setNumbers(Map.of(field.path(),value),registries);
    }
    public void setNumbers(Map<List<String>,String> changes,HolderLookup.Provider registries) {
        var before=json.deepCopy();
        try{
            var known=new HashSet<List<String>>();numericFields().forEach(f->known.add(f.path()));
            for(var change:changes.entrySet()){
                String value=change.getValue();
                if(!known.contains(change.getKey())||value==null||!value.matches("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?"))throw new IllegalArgumentException("vjrm.error.number");
                var field=new Field(change.getKey(),false,false);boolean string=get(field).getAsJsonPrimitive().isString();
                set(field,string?new JsonPrimitive(value):new JsonPrimitive(new java.math.BigDecimal(value)));
            }
            var decoded=decode(registries);
            // A permissive integer codec may silently truncate/overflow a number. Check fields the
            // serializer also encodes, while retaining unknown extension fields in the original JSON.
            Optional<JsonElement> encoded;
            try{encoded=Recipe.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE),decoded).result();}catch(RuntimeException ex){encoded=Optional.empty();}
            if(encoded.isPresent()&&encoded.get().isJsonObject()){
                var roundtrip=new RecipeDocument(encoded.get().getAsJsonObject());
                for(var change:changes.entrySet()){
                    JsonElement value;
                    try{value=roundtrip.get(new Field(change.getKey(),false,false));}catch(RuntimeException ex){continue;}
                    if(value==null||!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isNumber())continue;
                    var expected=new java.math.BigDecimal(change.getValue());var actual=value.getAsBigDecimal();
                    var difference=expected.subtract(actual).abs();
                    boolean integral=expected.stripTrailingZeros().scale()<=0;
                    var tolerance=integral?java.math.BigDecimal.ZERO:expected.abs().max(java.math.BigDecimal.ONE).multiply(new java.math.BigDecimal("0.000001"));
                    if(difference.compareTo(tolerance)>0)throw new IllegalArgumentException("vjrm.error.number_range");
                }
            }
        }catch(RuntimeException ex){json=before;throw ex;}
    }
    public String type() { return json.get("type").getAsString(); }
    public Recipe<?> decode(HolderLookup.Provider registries) {
        return Recipe.CODEC.parse(registries.createSerializationContext(JsonOps.INSTANCE), json).getOrThrow();
    }
    public static RecipeDocument copy(Recipe<?> recipe, HolderLookup.Provider registries) {
        return new RecipeDocument(Recipe.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), recipe).getOrThrow().getAsJsonObject());
    }
    public static RecipeDocument template(String type) {
        JsonObject j = new JsonObject(); j.addProperty("type", "minecraft:" + type);
        JsonElement stone = new JsonPrimitive("minecraft:stone");
        j.add("result", JsonParser.parseString("{\"id\":\"minecraft:stone\",\"count\":1}"));
        switch (type) {
            case "crafting_shaped" -> {
                JsonArray pattern = new JsonArray(); pattern.add("ABC"); pattern.add("DEF"); pattern.add("GHI"); j.add("pattern", pattern);
                JsonObject key = new JsonObject(); for (char c = 'A'; c <= 'I'; c++) key.add(String.valueOf(c), stone.deepCopy()); j.add("key", key);
            }
            case "crafting_shapeless" -> { JsonArray a = new JsonArray(); a.add(stone); j.add("ingredients", a); }
            case "smithing_transform" -> {
                j.add("template", new JsonPrimitive("minecraft:netherite_upgrade_smithing_template"));
                j.add("base", new JsonPrimitive("minecraft:diamond_sword"));
                j.add("addition", new JsonPrimitive("minecraft:netherite_ingot"));
                j.add("result", JsonParser.parseString("{\"id\":\"minecraft:netherite_sword\",\"count\":1}"));
            }
            default -> {
                j.add("ingredient", stone);
                if (!type.equals("stonecutting")) { j.addProperty("experience", 0.0); j.addProperty("cookingtime", type.equals("campfire_cooking") ? 600 : 200); }
            }
        }
        return new RecipeDocument(j);
    }
    public List<Field> fields() {
        List<Field> out=new ArrayList<>();scan(json,new ArrayList<>(),out);
        manualFields.keySet().removeIf(path->!JsonFieldPaths.exists(json,path));
        out.removeIf(f->manualFields.containsKey(f.path()));out.addAll(manualFields.values());
        return List.copyOf(out);
    }
    private void scan(JsonElement node, List<String> path, List<Field> out) {
        String label = String.join("/", path).toLowerCase(Locale.ROOT);
        if(label.contains("condition"))return;
        if(type().startsWith("thaumaturge:")&&node.isJsonObject()&&node.getAsJsonObject().has("aspect")&&node.getAsJsonObject().get("aspect").isJsonPrimitive()){out.add(new Field(path,false,false,"aspect"));return;}
        if(node.isJsonObject()&&node.getAsJsonObject().has("neoforge:ingredient_type")){out.add(new Field(path,false,label.contains("result")||label.contains("output")));return;}
        String chemical=ChemicalSupport.kind(node,path,json);
        if(!chemical.isEmpty()){out.add(new Field(List.copyOf(path),false,label.contains("result")||label.contains("output"),chemical));return;}
        if (node.isJsonObject()) {
            JsonObject o = node.getAsJsonObject();
            if(o.has("ingredient")&&(o.has("count")||o.has("amount"))){
                var inner=new ArrayList<Field>();scan(o.get("ingredient"),path,inner);
                if(inner.size()==1&&inner.getFirst().path().equals(path)){out.add(inner.getFirst());return;}
            }
            Identifier stackId=o.has("id") && o.get("id").isJsonPrimitive()?Identifier.tryParse(o.get("id").getAsString()):null;
            boolean fluid = o.has("amount") && o.has("id") || o.has("fluid") && o.get("fluid").isJsonPrimitive() || o.has("amount") && o.has("type") && o.get("type").isJsonPrimitive() && o.get("type").getAsString().startsWith("neoforge:") && !o.has("item") || label.contains("fluid") && o.has("tag") || (stackId!=null && (label.contains("fluid") || BuiltInRegistries.FLUID.containsKey(stackId) && !BuiltInRegistries.ITEM.containsKey(stackId)));
            if(o.has("type")&&o.get("type").isJsonPrimitive()&&o.get("type").getAsString().contains("fluid"))fluid=true;
            boolean item = o.has("item") && o.get("item").isJsonPrimitive() || o.has("tag") || (stackId!=null&&BuiltInRegistries.ITEM.containsKey(stackId));
            if (!path.isEmpty() && (fluid || item) && (o.has("fluid")||item||stackId!=null)) {
                out.add(new Field(List.copyOf(path), fluid, label.contains("result") || label.contains("output"))); return;
            }
            for (var e : o.entrySet()) { var p = new ArrayList<>(path); p.add(e.getKey()); scan(e.getValue(), p, out); }
        } else if (node.isJsonArray()) {
            // Alternative ingredients form one field, not independent slots.
            JsonArray a = node.getAsJsonArray();
            if (!a.isEmpty() && !SLOT_ARRAYS.contains(path.getLast()) && itemPredicateShape(a)) {
                out.add(new Field(List.copyOf(path), false, label.contains("result")||label.contains("output"))); return;
            }
            for (int i=0; i<a.size(); i++) { var p = new ArrayList<>(path); p.add(Integer.toString(i)); scan(a.get(i), p, out); }
        } else if(node.isJsonPrimitive()&&node.getAsJsonPrimitive().isString()&&!path.isEmpty()){
            String last=path.getLast(),value=node.getAsString();
            boolean tag=value.startsWith("#");Identifier id=Identifier.tryParse(tag?value.substring(1):value);
            if(id!=null&&!Set.of("type","tag","group","category","id","item","fluid").contains(last)&&
                (ingredientPath(path)||label.contains("result")||label.contains("output")||label.contains("input"))&&
                (tag||BuiltInRegistries.ITEM.containsKey(id)||BuiltInRegistries.FLUID.containsKey(id))){
                boolean fluid=label.contains("fluid")||!tag&&!BuiltInRegistries.ITEM.containsKey(id);
                out.add(new Field(List.copyOf(path),fluid,label.contains("result")||label.contains("output")));
            }
        }
    }
    private static boolean ingredientPath(List<String> path){
        if(path.isEmpty())return false;
        String label=String.join("/",path).toLowerCase(Locale.ROOT);
        if(path.size()>1&&SLOT_ARRAYS.contains(path.get(path.size()-2)))return true;
        return path.size()==2&&path.getFirst().equals("key")||label.contains("ingredient")||path.getFirst().equals("components")||Set.of("template","base","addition","catalyst").contains(path.getLast());
    }
    public JsonElement get(Field f) {
        return JsonFieldPaths.get(json,f.path());
    }
    public void set(Field f, JsonElement value) {
        JsonElement e = json; var p = f.path();
        for (int i=0; i<p.size()-1; i++) e = e.isJsonArray() ? e.getAsJsonArray().get(Integer.parseInt(p.get(i))) : e.getAsJsonObject().get(p.get(i));
        String last = p.getLast();
        if (e.isJsonArray()) e.getAsJsonArray().set(Integer.parseInt(last), value.deepCopy()); else e.getAsJsonObject().add(last, value.deepCopy());
    }
    public int quantity(Field field){
        if(field.raw())return 1;
        var value=get(field);
        if(value.isJsonObject()){
            var object=value.getAsJsonObject();String key=field.fluid()||field.aspect()?"amount":"count";
            if(object.has(key))return object.get(key).getAsInt();
            if(object.has("ingredient")&&object.has("amount"))return object.get("amount").getAsInt();
        }
        var parent=predicateQuantity(field);
        if(parent!=null)return parent.get("count").getAsInt();
        return field.fluid()&&!field.output()?1000:1;
    }
    /** Slot role does not select the codec: machine outputs can contain item/tag predicates. */
    public void setQuantity(Field field,int count){
        if(field.raw()||count<1)throw new IllegalArgumentException("vjrm.error.amount");
        var root=get(field).deepCopy();
        if(root.isJsonObject()){
            var object=root.getAsJsonObject();
            if(object.has("ingredient")&&object.has("amount"))object.addProperty("amount",count);
            else if(field.fluid())object.addProperty("amount",count);
            else if(object.has("count")||field.output()&&!itemPredicate(field))object.addProperty("count",count);
        }
        set(field,root);
        var parent=predicateQuantity(field);if(parent!=null)parent.addProperty("count",count);
    }
    private boolean itemPredicate(Field field){
        if(field.fluid()||field.raw()||!field.chemical().isEmpty())return false;
        var root=get(field);
        return atom(root)!=root||itemPredicateShape(root);
    }
    private static boolean itemPredicateShape(JsonElement value){
        if(value.isJsonPrimitive()&&value.getAsJsonPrimitive().isString()){
            String id=value.getAsString();
            return Identifier.tryParse(id.startsWith("#")?id.substring(1):id)!=null;
        }
        if(value.isJsonObject()){
            var object=value.getAsJsonObject();
            return !object.has("id")&&(object.has("item")||object.has("tag")||object.has("neoforge:ingredient_type"));
        }
        return value.isJsonArray()&&!value.getAsJsonArray().isEmpty()&&value.getAsJsonArray().asList().stream().allMatch(RecipeDocument::itemPredicateShape);
    }
    /** A selected predicate can keep its count on the enclosing sized-output object. */
    private JsonObject predicateQuantity(Field field){
        if(field.path().size()<2||!itemPredicate(field))return null;
        var parent=JsonFieldPaths.get(json,field.path().subList(0,field.path().size()-1));
        return parent.isJsonObject()&&parent.getAsJsonObject().has("count")?parent.getAsJsonObject():null;
    }
    public boolean matches(Field f, Object value, HolderLookup.Provider registries) {
        if(f.raw())return false;
        if(f.aspect())return AspectSupport.isStack(value)&&get(f).getAsJsonObject().get("aspect").getAsString().equals(AspectSupport.id(value));
        if(!f.chemical().isEmpty())return ChemicalSupport.isStack(value)&&values(f,registries).stream().anyMatch(v->ChemicalSupport.stackKind(v).equals(ChemicalSupport.stackKind(value))&&ChemicalSupport.id(v).equals(ChemicalSupport.id(value)));
        try {
            var ops = registries.createSerializationContext(JsonOps.INSTANCE);
            JsonElement atom=atom(get(f));
            if (value instanceof ItemStack item && !f.fluid()) {
                if(f.output()&&!itemPredicate(f)||atom.isJsonPrimitive()&&!itemPredicate(f))return values(f,registries).stream().filter(v->v instanceof ItemStack).map(v->(ItemStack)v).anyMatch(s->ItemStack.isSameItemSameComponents(s,item));
                return Ingredient.CODEC.parse(ops, atom).result().map(i -> i.test(item)).orElseGet(()->values(f,registries).stream().filter(v->v instanceof ItemStack).map(v->(ItemStack)v).anyMatch(s->ItemStack.isSameItemSameComponents(s,item)));
            }
            if (value instanceof FluidStack fluid && f.fluid()) {
                return values(f,registries).stream().filter(v->v instanceof FluidStack).map(v->(FluidStack)v).anyMatch(s->s.getFluid()==fluid.getFluid());
            }
        } catch (RuntimeException ignored) { }
        return false;
    }
    private static JsonElement itemIngredient(ItemStack stack,HolderLookup.Provider registries){
        Ingredient ingredient=stack.getComponentsPatch().isEmpty()?Ingredient.of(stack.getItem()):net.neoforged.neoforge.common.crafting.DataComponentIngredient.of(false,stack.getComponentsPatch(),stack.getItem());
        return Ingredient.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE),ingredient).getOrThrow();
    }
    private static JsonObject clearItemPredicate(JsonElement existing){
        var changed=existing.isJsonObject()?existing.getAsJsonObject():new JsonObject();
        for(String key:List.of("item","id","tag","fabric:type","type","neoforge:ingredient_type","strict","items","base","components","nbt","ingredients","subtracted"))changed.remove(key);
        return changed;
    }
    public void accept(Field f, Object value, int count, HolderLookup.Provider registries) {
        if(f.raw())throw new IllegalArgumentException("vjrm.error.ingredient");
        if(f.aspect()){if(!AspectSupport.isStack(value)||count<1)throw new IllegalArgumentException("vjrm.error.aspect");var changed=get(f).getAsJsonObject().deepCopy();changed.addProperty("aspect",AspectSupport.id(value));changed.addProperty("amount",count);AspectSupport.fromJson(changed,registries);set(f,changed);return;}
        if(!f.chemical().isEmpty()){accept(f,value,(long)count,registries);return;}
        boolean predicate=itemPredicate(f);
        JsonElement root=get(f).deepCopy(),existing=atom(root);
        boolean nested=root!=existing;
        if(value instanceof ItemStack stack&&!f.fluid()&&(!f.output()||predicate)&&!(existing.isJsonObject()&&existing.getAsJsonObject().has("id"))&&(!existing.isJsonPrimitive()||!stack.getComponentsPatch().isEmpty())){
            var changed=clearItemPredicate(existing);var encoded=itemIngredient(stack,registries);
            JsonElement replacement;
            if(encoded.isJsonObject()){for(var entry:encoded.getAsJsonObject().entrySet())changed.add(entry.getKey(),entry.getValue());replacement=changed;}
            else if(changed.size()>0){changed.addProperty("item",encoded.getAsString());replacement=changed;}
            else replacement=encoded;
            if(changed.has("count"))changed.addProperty("count",count);
            if(nested)root.getAsJsonObject().add("ingredient",replacement);else root=replacement;
        }else if(existing.isJsonPrimitive() || existing.isJsonArray()||existing.isJsonObject()&&existing.getAsJsonObject().has("neoforge:ingredient_type")){
            String id=value instanceof ItemStack s?BuiltInRegistries.ITEM.getKey(s.getItem()).toString():value instanceof FluidStack s?BuiltInRegistries.FLUID.getKey(s.getFluid()).toString():null;
            if(id==null)throw new IllegalArgumentException("vjrm.error.ingredient");
            if(nested)root.getAsJsonObject().addProperty("ingredient",id);else root=new JsonPrimitive(id);
        }else{
            JsonObject changed=existing.isJsonObject()?existing.getAsJsonObject():new JsonObject();
            if(value instanceof ItemStack stack&&!f.fluid()){
                boolean itemKey=predicate||changed.has("item")||!f.output()&&!changed.has("id");
                changed.remove("tag");changed.addProperty(itemKey?"item":"id",BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
                if(!predicate&&(f.output()||changed.has("id"))){
                    changed.remove("components");
                    var encoded=net.minecraft.world.item.ItemStackTemplate.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE),net.minecraft.world.item.ItemStackTemplate.fromNonEmptyStack(stack.copyWithCount(count))).getOrThrow().getAsJsonObject();
                    if(encoded.has("components"))changed.add("components",encoded.get("components"));
                    changed.addProperty("count",count);
                }else if(changed.has("count"))changed.addProperty("count",count);
            }else if(value instanceof FluidStack fluid&&f.fluid()){
                changed.remove("tag");
                if(changed.has("type") && Set.of("neoforge:tag","neoforge:single").contains(changed.get("type").getAsString()))changed.addProperty("type","neoforge:single");
                changed.addProperty(changed.has("id")?"id":"fluid",BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString());
                changed.remove("components");
                var encoded=FluidStack.CODEC.encodeStart(registries.createSerializationContext(JsonOps.INSTANCE),fluid.copyWithAmount(count)).getOrThrow().getAsJsonObject();
                if(encoded.has("components"))changed.add("components",encoded.get("components"));
                if(!nested||changed.has("amount"))changed.addProperty("amount",count);
            }else throw new IllegalArgumentException("vjrm.error.ingredient");
            if(nested)root.getAsJsonObject().add("ingredient",changed);else root=changed;
        }
        if(nested){var object=root.getAsJsonObject();if(object.has("amount"))object.addProperty("amount",count);else if(object.has("count"))object.addProperty("count",count);}
        set(f,root);
        var parent=predicateQuantity(f);if(parent!=null)parent.addProperty("count",count);
    }
    public void accept(Field f,Object value,long count,HolderLookup.Provider registries) {
        if(f.chemical().isEmpty()||f.aspect()){accept(f,value,Math.toIntExact(count),registries);return;}
        if(count<1||!ChemicalSupport.isStack(value)||!f.chemical().equals(ChemicalSupport.stackKind(value)))throw new IllegalArgumentException("vjrm.error.chemical");
        set(f,ChemicalSupport.replace(get(f),f.chemical(),f.output(),ChemicalSupport.id(value),false,count));
    }
    public long chemicalAmount(Field field){return field.aspect()?quantity(field):ChemicalSupport.amount(get(field));}
    public void chemicalTag(Field field,String tag,long amount){
        if(field.output()||field.chemical().isEmpty()||Identifier.tryParse(tag)==null||amount<1)throw new IllegalArgumentException("vjrm.error.tag");
        set(field,ChemicalSupport.replace(get(field),field.chemical(),false,tag,true,amount));
    }
    public void acceptRepeated(List<Field> group,Object value,int repetitions,HolderLookup.Provider registries) {
        // Update members individually so extension fields survive a replacement.
        for(var f:group)accept(f,value,1,registries);
        repeat(group,repetitions);
    }
    public void tagRepeated(List<Field> group,String tag,int repetitions){
        for(var f:group)tag(f,tag);
        repeat(group,repetitions);
    }
    public void setRepeatedQuantity(List<Field> group,int repetitions){repeat(group,repetitions);}
    private void repeat(List<Field> group,int repetitions){
        if(group.isEmpty() || repetitions<1 || repetitions>64)throw new IllegalArgumentException("vjrm.error.amount");
        for(var f:group)if(f.path().size()!=2 || !f.path().getFirst().equals("ingredients") || f.fluid() || f.output())throw new IllegalArgumentException("vjrm.error.ingredient");
        var indices=new TreeSet<Integer>();group.forEach(f->indices.add(Integer.parseInt(f.path().getLast())));
        var inputs=json.getAsJsonArray("ingredients");var replacement=inputs.get(indices.first()).deepCopy();var changed=new JsonArray();
        int retained=0;
        for(int i=0;i<inputs.size();i++){
            if(!indices.contains(i))changed.add(inputs.get(i));
            else if(retained++<repetitions)changed.add(inputs.get(i));
            if(i==indices.last())for(int extra=group.size();extra<repetitions;extra++)changed.add(replacement.deepCopy());
        }
        json.add("ingredients",changed);
    }
    private static JsonElement atom(JsonElement value){return value.isJsonObject()&&value.getAsJsonObject().has("ingredient")?value.getAsJsonObject().get("ingredient"):value;}
    public List<?> values(Field f,HolderLookup.Provider registries){
        if(f.raw())return List.of();
        if(f.aspect())return List.of(AspectSupport.fromJson(get(f),registries));
        if(!f.chemical().isEmpty())return ChemicalSupport.values(get(f),f.chemical(),f.output(),registries.createSerializationContext(JsonOps.INSTANCE));
        var ops=registries.createSerializationContext(JsonOps.INSTANCE);JsonElement raw=get(f),leaf=atom(raw);
        int quantity=quantity(f);
        if(f.fluid()){
            var ingredient=net.neoforged.neoforge.fluids.crafting.FluidIngredient.CODEC.parse(ops,leaf).result();
            if(ingredient.isPresent()){int amount=quantity;return ingredient.get().fluids().stream().map(h->new FluidStack(h,amount)).toList();}
            String id=leaf.isJsonPrimitive()?leaf.getAsString():leaf.isJsonObject()&&leaf.getAsJsonObject().has("id")?leaf.getAsJsonObject().get("id").getAsString():null;
            if(id!=null&&BuiltInRegistries.FLUID.containsKey(Identifier.parse(id)))return List.of(new FluidStack(BuiltInRegistries.FLUID.getValue(Identifier.parse(id)),quantity));
        }else{
            if(!f.output()||itemPredicate(f)){
                var ingredient=Ingredient.CODEC.parse(ops,leaf).result();
                if(ingredient.isPresent()){int count=quantity;return ingredient.get().display().resolveForStacks(new net.minecraft.util.context.ContextMap.Builder().withParameter(net.minecraft.world.item.crafting.display.SlotDisplayContext.REGISTRIES,registries).create(net.minecraft.world.item.crafting.display.SlotDisplayContext.CONTEXT)).stream().map(stack->stack.copyWithCount(count)).toList();}
            }
            var stack=net.minecraft.world.item.ItemStackTemplate.CODEC.parse(ops,leaf).result();if(stack.isPresent())return List.of(stack.get().create());
            String id=leaf.isJsonPrimitive()?leaf.getAsString():leaf.isJsonObject()&&leaf.getAsJsonObject().has("item")?leaf.getAsJsonObject().get("item").getAsString():null;
            if(id!=null&&BuiltInRegistries.ITEM.containsKey(Identifier.parse(id)))return List.of(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(id)),quantity));
        }
        return List.of();
    }
    public void tag(Field f, String tag) {
        if(f.raw()||f.aspect())throw new IllegalArgumentException("vjrm.error.tag");
        if(!f.chemical().isEmpty()){chemicalTag(f,tag,chemicalAmount(f));return;}
        if (f.output()&&!itemPredicate(f) || Identifier.tryParse(tag) == null) throw new IllegalArgumentException("vjrm.error.tag");
        JsonElement root=get(f).deepCopy(),leaf=atom(root);
        if(leaf.isJsonPrimitive()||leaf.isJsonArray()||leaf.isJsonObject()&&leaf.getAsJsonObject().has("neoforge:ingredient_type")){
            if(root!=leaf)root.getAsJsonObject().addProperty("ingredient","#"+tag);else root=new JsonPrimitive("#"+tag);
            set(f,root);return;
        }
        JsonObject o=f.fluid()?(leaf.isJsonObject()?leaf.getAsJsonObject():new JsonObject()):clearItemPredicate(leaf);o.remove("item");o.remove("id");o.remove("fluid");o.addProperty("tag",tag);
        if(f.fluid() && o.has("type") && Set.of("neoforge:single","neoforge:tag").contains(o.get("type").getAsString())){o.addProperty("type","neoforge:tag");o.remove("components");}
        if(root!=leaf)root.getAsJsonObject().add("ingredient",o);else root=o;
        set(f,root);
    }
    public void tag(Field field,String tag,int count){
        if(count<1)throw new IllegalArgumentException("vjrm.error.amount");
        tag(field,tag);
        if(get(field).isJsonObject()){
            var value=get(field).getAsJsonObject();
            String key=field.fluid()||field.aspect()?"amount":"count";
            if(field.fluid()||value.has(key))value.addProperty(key,count);
        }
        var parent=predicateQuantity(field);if(parent!=null)parent.addProperty("count",count);
    }
    public void remove(Field f) {
        var path=f.path();
        if(f.output()||f.raw()||!fields().contains(f))throw new IllegalArgumentException("vjrm.error.required");
        // A saved manual binding may refer to a parameter or condition in another recipe.
        if(manualFields.containsKey(path)){
            var value=get(f);
            String label=f.label().toLowerCase(Locale.ROOT);
            if(label.contains("condition")||label.contains("result")||label.contains("output")||
                    value.isJsonNull()||value.isJsonPrimitive()&&!value.getAsJsonPrimitive().isString())
                throw new IllegalArgumentException("vjrm.error.required");
        }
        // A shaped key may appear more than once in the pattern: clearing it clears every occurrence.
        if (path.size()==2 && path.getFirst().equals("key") && json.has("pattern")) {
            String symbol = path.getLast(); JsonArray a = json.getAsJsonArray("pattern");
            for (int i=0;i<a.size();i++) a.set(i, new JsonPrimitive(a.get(i).getAsString().replace(symbol, " ")));
        }
        // Remove exactly the bound input. The caller validates the entire draft with its serializer.
        var parent=JsonFieldPaths.get(json,path.subList(0,path.size()-1));
        if(parent.isJsonArray())parent.getAsJsonArray().remove(Integer.parseInt(path.getLast()));
        else parent.getAsJsonObject().remove(path.getLast());
    }
    public void addCraftingInput(int gridIndex,ItemStack stack,HolderLookup.Provider registries) {
        addCraftingInput(gridIndex,stack,false,registries);
    }
    public void addCraftingInput(int gridIndex,ItemStack stack,boolean emiGrid,HolderLookup.Provider registries) {
        JsonElement ingredient=itemIngredient(stack,registries);
        if(type().equals("minecraft:crafting_shapeless")) {
            var inputs=json.getAsJsonArray("ingredients");if(inputs.size()>=9)throw new IllegalArgumentException("vjrm.error.required");inputs.add(ingredient);return;
        }
        JsonArray pattern=json.getAsJsonArray("pattern");JsonObject keys=json.getAsJsonObject("key");
        int minX=3,minY=3,maxX=-1,maxY=-1;
        for(int y=0;y<pattern.size();y++)for(int x=0;x<pattern.get(y).getAsString().length();x++)if(pattern.get(y).getAsString().charAt(x)!=' '){minX=Math.min(minX,x);minY=Math.min(minY,y);maxX=Math.max(maxX,x);maxY=Math.max(maxY,y);}
        int w=maxX-minX+1,h=maxY-minY+1;char[] cells="         ".toCharArray();
        for(int y=0;y<h;y++)for(int x=0;x<w;x++)cells[emiGrid?emiCraftingIndex(y*w+x,w,h):craftingIndex(y*w+x,w,h)]=pattern.get(y+minY).getAsString().charAt(x+minX);
        char symbol='A';while(keys.has(String.valueOf(symbol)))symbol++;
        cells[gridIndex]=symbol;keys.add(String.valueOf(symbol),ingredient);
        JsonArray rows=new JsonArray();for(int y=0;y<3;y++)rows.add(new String(cells,y*3,3));json.add("pattern",rows);
    }
    public static int craftingIndex(int i,int w,int h) {
        if(w==1)return h==1?4:i*3+1;if(h==1)return i+3;if(w==2)return i+(i>1?1:0)+(i>3?1:0);return h==2?i+3:i;
    }
    public static int emiCraftingIndex(int i,int w,int h) { return i/w*3+i%w+(w==1?1:0)+(h==1?3:0); }
}
