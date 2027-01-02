package com.pureneko.vjrm;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.pureneko.vjrm.export.*;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.crafting.Recipe;
import net.neoforged.neoforge.common.conditions.ICondition;
import java.nio.file.*;

final class DatapackManagementChecks {
    static int run() throws Exception {
        Path base=Path.of("build/verification/managed-pack-check-"+System.nanoTime()).toAbsolutePath();
        ManagedDatapacks packs=new ManagedDatapacks(base.resolve("datapacks"),base.resolve("data/vjrm/backups"));
        packs.create("alpha");packs.create("beta");
        var id=Identifier.fromNamespaceAndPath("vjrm_check","sample/recipe");
        var recipe=com.pureneko.vjrm.recipe.RecipeDocument.template("smelting").json();
        packs.save("alpha",id,recipe,false,false,"external-pack");
        if(!packs.entries("alpha").getFirst().kind().equals("override"))throw new AssertionError("External override was not recorded");
        try{packs.save("beta",id,recipe,false,false,"");throw new AssertionError("Cross-pack recipe conflict was accepted");}
        catch(ManagedDatapacks.Conflict conflict){if(!conflict.pack.equals("alpha"))throw conflict;}
        packs.move("alpha","beta",id);
        if(!packs.entries("alpha").isEmpty()||!packs.entries("beta").getFirst().source().equals("external-pack"))throw new AssertionError("Moving a recipe lost its source marker");
        DatapackOperations.execute(packs,"disable","beta","",id.toString(),"",true,"");
        var disabled=packs.get("beta",id);
        if(!disabled.equals(JsonParser.parseString("{\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}]}"))
                ||ICondition.getConditionally(Recipe.DIRECT_CODEC,JsonOps.INSTANCE,disabled).isPresent())throw new AssertionError("Invalid NeoForge disable condition: "+disabled);
        if(!packs.entries("beta").getFirst().kind().equals("disabled"))throw new AssertionError("Disable condition was not written");
        try(var archive=new java.util.zip.ZipFile(packs.zip("beta").toFile())){
            var entry=archive.getEntry("data/vjrm_check/recipe/sample/recipe.json");
            if(entry==null)throw new AssertionError("Missing disabled recipe in ZIP");
            try(var in=archive.getInputStream(entry)){
                var exported=JsonParser.parseString(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
                if(!disabled.equals(exported))throw new AssertionError("ZIP lost disable condition");
            }
        }
        var legacy=JsonParser.parseString("{\"neoforge:conditions\":[{\"type\":\"neoforge:false\"}]}").getAsJsonObject();
        packs.save("beta",id,legacy,true,false,"");
        if(packs.info("beta").disabled()!=1||!packs.get("beta",id).equals(legacy))throw new AssertionError("Legacy rule lost or rewritten");
        if(ManagedDatapacks.isDisabled(JsonParser.parseString("{\"neoforge:conditions\":[{\"type\":null},{\"type\":\"neoforge:mod_loaded\"}]}").getAsJsonObject()))
            throw new AssertionError("Unrelated conditions marked disabled");
        DatapackOperations.execute(packs,"enable","beta","",id.toString(),"",false,"");
        if(!packs.entries("beta").isEmpty())throw new AssertionError("Removing a disable condition failed");
        System.out.println("PASS NeoForge neoforge:never recipe codec and ZIP, legacy disable recognition and restore, unrelated conditions");
        Path zip=packs.zip("beta");if(!Files.isRegularFile(zip)||Files.size(zip)==0)throw new AssertionError("Datapack ZIP was not created");
        packs.backup("beta");String backup=packs.backups().getFirst().name();
        packs.restore(backup,"restored");if(!packs.entries("restored").isEmpty())throw new AssertionError("Backup restore failed");
        packs.backup("restored");packs.cleanup(0);if(!packs.backups().isEmpty())throw new AssertionError("Zero-day retention did not purge backups");
        packs.backup("alpha");String retained=packs.backups().getFirst().name();
        packs.cleanup(-1);if(packs.backups().isEmpty())throw new AssertionError("Permanent retention removed a backup");
        packs.cleanup(7);if(packs.backups().isEmpty())throw new AssertionError("Recent backup expired too early");
        Files.setLastModifiedTime(base.resolve("data/vjrm/backups").resolve(retained),java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()-8L*86400000));
        packs.cleanup(7);if(!packs.backups().isEmpty())throw new AssertionError("Expired backup was not removed");
        try{packs.create("../outside");throw new AssertionError("Traversal accepted");}catch(java.io.IOException expected){}
        Path foreign=base.resolve("datapacks/foreign");Files.createDirectories(foreign);Files.writeString(foreign.resolve("pack.mcmeta"),"{}");
        try{packs.save("foreign",id,recipe,true,false,"");throw new AssertionError("Foreign pack was modified");}catch(java.io.IOException expected){}
        try{packs.backup("foreign");throw new AssertionError("Foreign pack was deleted");}catch(java.io.IOException expected){}
        if(!Files.exists(foreign.resolve("pack.mcmeta")))throw new AssertionError("Foreign data was lost");
        System.out.println("PASS managed datapacks: conflicts, source metadata, moves, disable/restore, ZIP, backups, retention and ownership boundaries");
        return 17;
    }
    private DatapackManagementChecks(){}
}
