package com.pureneko.vjrm.client;

import com.pureneko.vjrm.TestMachineRecipe;
import dev.emi.emi.api.*;
import dev.emi.emi.api.recipe.*;
import dev.emi.emi.api.stack.*;
import dev.emi.emi.api.neoforge.NeoForgeEmiStack;
import dev.emi.emi.api.render.EmiTexture;
import dev.emi.emi.api.widget.WidgetHolder;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import java.util.*;

/** A real native EMI category with a background, text, arrow, item slots and a tank. */
@EmiEntrypoint
public final class VerificationEmiPlugin implements EmiPlugin {
    static EmiRecipe display;
    static int backgroundDraws;
    public void register(EmiRegistry registry){
        var category=new EmiRecipeCategory(ResourceLocation.fromNamespaceAndPath("vjrm_verify","native_machine"),EmiStack.of(Items.FURNACE));registry.addCategory(category);
        var holder=registry.getRecipeManager().getAllRecipesFor(TestMachineRecipe.TYPE).getFirst();var recipe=holder.value();
        display=new EmiRecipe(){
            public EmiRecipeCategory getCategory(){return category;}
            public ResourceLocation getId(){return holder.id();}
            public List<EmiIngredient> getInputs(){
                var inputs=new ArrayList<EmiIngredient>();
                inputs.add(EmiIngredient.of(Arrays.stream(recipe.input().getItems()).map(EmiStack::of).toList(),recipe.input().count()));
                inputs.add(EmiIngredient.of(Arrays.stream(recipe.fluidInput().getFluids()).map(NeoForgeEmiStack::of).toList(),recipe.fluidInput().amount()));
                for(var item:SourceSlotChecks.INPUTS)inputs.add(EmiStack.of(item));
                return inputs;
            }
            public List<EmiIngredient> getCatalysts(){return List.of(EmiStack.of(Items.COAL));}
            public List<EmiStack> getOutputs(){return List.of(EmiStack.of(recipe.result()));}
            public int getDisplayWidth(){return 200;}
            public int getDisplayHeight(){return 66;}
            public void addWidgets(WidgetHolder widgets){
                widgets.addDrawable(0,0,getDisplayWidth(),66,(g,x,y,d)->{backgroundDraws++;g.fill(0,0,getDisplayWidth(),66,0xFF34445B);g.renderOutline(0,0,getDisplayWidth(),66,0xFF80B8E8);});
                widgets.addText(net.minecraft.network.chat.Component.literal("Native EMI machine"),5,5,0xFFFFFF,false);
                widgets.addText(net.minecraft.network.chat.Component.literal("duration: "+recipe.duration()),5,53,0xFFFFFF,false);
                widgets.addTexture(EmiTexture.EMPTY_ARROW,148,24);
                var inputs=getInputs();
                widgets.addSlot(inputs.getFirst(),5,24);
                widgets.addTank(inputs.get(1),25,20,18,30,1000);
                for(int i=2;i<inputs.size();i++)widgets.addSlot(inputs.get(i),5+20*i,24);
                widgets.addSlot(getCatalysts().getFirst(),125,24);
                widgets.addSlot(getOutputs().getFirst(),175,24).recipeContext(this);
            }
        };
        registry.addRecipe(display);
    }
}
