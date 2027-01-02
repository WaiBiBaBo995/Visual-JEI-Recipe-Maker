package com.pureneko.vjrm;

import com.google.gson.*;
import com.pureneko.vjrm.recipe.*;
import com.pureneko.vjrm.export.DatapackExporter;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.resources.Identifier;
import java.nio.file.*;
import java.util.*;

/** Opt-in checks against live 26.3 registries and the complete vanilla recipe set. */
public final class PortServerChecks {
    public static void check(boolean value,String reason){if(!value)throw new AssertionError(reason);}
    public static void run(net.minecraft.server.MinecraftServer server)throws Exception{
        if(!Boolean.getBoolean("vjrm.verifyServer"))return;
        var registries=server.registryAccess();
        Path output=Path.of("../../build/verification/server");Files.createDirectories(output);
        try{
            DatapackManagementChecks.run();
            FieldProfileChecks.run();
            ItemPredicateChecks.run(registries);
            inputRemovalChecks();
            IngredientDataChecks.run(registries);
            IngredientDataChecks.export(server);
            for(String type:RecipeDocument.TYPES){
                var doc=RecipeDocument.template(type);doc.decode(registries);
                check(doc.fields().stream().anyMatch(f->!f.output()),"No input fields: "+type);
                var field=doc.fields().stream().filter(RecipeDocument.Field::output).findFirst().orElseThrow();
                doc.accept(field,new ItemStack(Items.DIAMOND),3,registries);
                var decoded=doc.decode(registries);
                var stack=decoded.display().getFirst().result().resolveForFirstStack(SlotDisplayContext.fromLevel(server.overworld()));
                check(stack.is(Items.DIAMOND)&&stack.getCount()==3,"Incorrect output: "+type);
                RecipeDocument.copy(decoded,registries).decode(registries);
                System.out.println("PASS 26.3 template "+type);
            }
            var shaped=RecipeDocument.template("crafting_shaped");
            check(shaped.fields().size()==10,"Compact shaped ingredients not detected");
            var input=shaped.fields().stream().filter(f->f.label().equals("key/A")).findFirst().orElseThrow();
            shaped.tag(input,"minecraft:logs",1);shaped.decode(registries);
            check(shaped.get(input).getAsString().equals("#minecraft:logs"),"Wrong tag JSON");
            check(shaped.matches(input,new ItemStack(Items.OAK_LOG),registries),"Compact tag did not match");
            shaped.accept(input,new ItemStack(Items.EMERALD),1,registries);shaped.decode(registries);
            check(shaped.get(input).getAsString().equals("minecraft:emerald"),"Compact item replacement failed");
            shaped.remove(input);shaped.addCraftingInput(0,new ItemStack(Items.DIAMOND),registries);shaped.decode(registries);
            var alternate=RecipeDocument.template("smelting").json();
            alternate.add("ingredient",JsonParser.parseString("[\"minecraft:stone\",\"minecraft:cobblestone\"]"));
            var alt=new RecipeDocument(alternate);alt.decode(registries);
            check(alt.fields().size()==2,"Alternative ingredient split into multiple fields");
            input=alt.fields().stream().filter(f->!f.output()).findFirst().orElseThrow();
            check(alt.values(input,registries).size()==2,"Alternative values not shown");
            alt.accept(input,new ItemStack(Items.DIRT),1,registries);alt.decode(registries);
            var numbers=RecipeDocument.template("smelting");
            var time=numbers.numericFields().stream().filter(f->f.label().equals("cookingtime")).findFirst().orElseThrow();
            numbers.setNumber(time,"321",registries);check(numbers.json().get("cookingtime").getAsInt()==321,"Numeric editing failed");
            var before=numbers.json();
            try{numbers.setNumber(time,"1.25",registries);throw new AssertionError("Fractional time accepted");}catch(IllegalArgumentException expected){}
            check(numbers.json().equals(before),"Invalid numeric edit was not rolled back");
            int total=0,withInputs=0;
            for(var holder:server.getRecipeManager().getRecipes()){
                var id=holder.id().identifier();
                if(server.getResourceManager().getResource(RecipeSource.resourceId(id)).isEmpty())continue;
                var source=RecipeSource.read(server,id);source.decode(registries);total++;
                if(source.fields().stream().anyMatch(f->!f.output()))withInputs++;
            }
            check(total>1000&&withInputs>900,"Vanilla source/field coverage too low: "+total+"/"+withInputs);
            var source=RecipeSource.read(server,Identifier.parse("vjrm:source_check"));
            check(source.json().get("source_marker").getAsInt()==37,"Source extension lost");
            Path pack=DatapackExporter.serverDatapackRoot(server,"vjrm_generated");
            if(Files.exists(pack.resolve("data/vjrm/recipe/port_export.json"))){
                var reloaded=RecipeSource.read(server,Identifier.parse("vjrm:port_export"));
                check(reloaded.json().get("cookingtime").getAsInt()==321,"Exported datapack was not loaded after restart");
                System.out.println("PASS exported 121.0 datapack loaded by real RecipeManager");
            }
            DatapackExporter.writePackMeta(pack);
            Path file=DatapackExporter.export(pack,"vjrm","port_export",numbers.json(),true);
            new RecipeDocument(JsonParser.parseString(Files.readString(file)).getAsJsonObject()).decode(registries);
            var meta=JsonParser.parseString(Files.readString(pack.resolve("pack.mcmeta"))).getAsJsonObject().getAsJsonObject("pack");
            for(String key : List.of("min_format", "max_format")) {
                check(JsonParser.parseString("[121,0]").equals(meta.get(key)), "Wrong datapack " + key + ": " + meta);
            }
            try{DatapackExporter.export(pack,"vjrm","../../../../escape",numbers.json(),false);throw new AssertionError("Path traversal accepted");}catch(java.io.IOException expected){}
            var fluidJson=RecipeDocument.template("smelting").json();
            fluidJson.add("hidden_fluid",JsonParser.parseString("{\"fluid\":\"minecraft:water\",\"amount\":81000}"));
            var fluidDoc=new RecipeDocument(fluidJson);var fluidField=fluidDoc.fields().stream().filter(RecipeDocument.Field::fluid).findFirst().orElseThrow();
            var fluid=(com.pureneko.vjrm.platform.FluidStack)fluidDoc.values(fluidField,registries).get(0);
            check(fluid.getAmount()==81000,"Fabric bucket unit lost");
            fluidDoc.accept(fluidField,new com.pureneko.vjrm.platform.FluidStack(net.minecraft.world.level.material.Fluids.LAVA,81000),40500,registries);fluidDoc.decode(registries);
            check(fluidDoc.get(fluidField).getAsJsonObject().get("amount").getAsInt()==40500,"Fluid replacement changed units");
            var buffer=net.fabricmc.fabric.api.networking.v1.FriendlyByteBufs.create();
            try{
                var response=new com.pureneko.vjrm.network.RecipeSourceNetwork.Response(37,"x".repeat(40000),"");
                com.pureneko.vjrm.network.VjrmNetworking.encode(response,buffer);
                check(response.equals(com.pureneko.vjrm.network.VjrmNetworking.decode(buffer)),"Source wire format failed");
            }finally{buffer.release();}
            var catalog=RecipeSource.catalog(server);check(catalog.stream().allMatch(s->Identifier.tryParse(s.id())!=null),"Catalog has ResourceKey text instead of ID");
            Files.writeString(output.resolve("result.txt"),"PASS: 8 templates; compact items/tags/alternatives; edit, add, remove; numeric rollback; "+total+" source recipes ("+withInputs+" with inputs); export/redecode and pack format 121.0; catalog; traversal rejection\n");
            System.out.println("PASS VJRM 26.3 SERVER CHECKS: "+total+" recipes");
        }catch(Throwable ex){
            ex.printStackTrace();Files.writeString(output.resolve("result.txt"),"FAIL: "+ex);
        }finally{server.halt(false);}
    }
    private static void inputRemovalChecks(){
        var original=JsonParser.parseString("""
            {"type":"test:machine","result":{"id":"minecraft:diamond"},
             "inputs":["minecraft:coal",["minecraft:stone","minecraft:dirt"],"minecraft:iron_ingot"],
             "additives":["#minecraft:logs","minecraft:redstone"],
             "components":["minecraft:quartz","minecraft:gold_ingot"],
             "conditions":[{"item":"minecraft:emerald"}],
             "machine":{"fluid_input":{"id":"minecraft:water","amount":250},"time":100,"enabled":true,"conditions":[{"item":"minecraft:stone"}]},
             "optional/slot":{"item":"minecraft:emerald"}}
            """).getAsJsonObject();
        var doc=new RecipeDocument(original);
        check(doc.fields().stream().noneMatch(f->f.path().contains("conditions")),"Conditions exposed as removable ingredients");
        if(doc.fields().stream().anyMatch(f->f.label().startsWith("inputs/1/")))throw new AssertionError("Alternatives split into separate slots");
        for(String label:List.of("inputs/1","additives/0","components/1","machine/fluid_input","optional~1slot")){
            doc.remove(doc.fields().stream().filter(f->f.label().equals(label)).findFirst().orElseThrow());
        }
        var expected=original.deepCopy();
        expected.getAsJsonArray("inputs").remove(1);expected.getAsJsonArray("additives").remove(0);
        expected.getAsJsonArray("components").remove(1);
        expected.getAsJsonObject("machine").remove("fluid_input");expected.remove("optional/slot");
        if(!doc.json().equals(expected))throw new AssertionError("Removal changed unrelated machine data");
        var raw=new RecipeDocument.Field(List.of("machine","time"),false,false,"",true);
        doc.addManualField(raw);
        for(var protectedField:List.of(raw,doc.fields().stream().filter(RecipeDocument.Field::output).findFirst().orElseThrow())){
            try{doc.remove(protectedField);throw new AssertionError("Deleted protected field "+protectedField.label());}
            catch(IllegalArgumentException expectedFailure){if(!doc.json().equals(expected))throw new AssertionError("Rejected removal changed JSON");}
        }
        for(String key:java.util.List.of("time","enabled","conditions")){
            var parameter=new RecipeDocument.Field(java.util.List.of("machine",key),false,false);
            doc.addManualField(parameter);
            try{doc.remove(parameter);throw new AssertionError("Deleted manually bound parameter "+parameter.label());}
            catch(IllegalArgumentException expectedFailure){if(!doc.json().equals(expected))throw new AssertionError("Manual protection changed JSON");}
        }
        System.out.println("PASS machine input removal, alternatives, fluid, escaped keys and protected fields");
    }
}
