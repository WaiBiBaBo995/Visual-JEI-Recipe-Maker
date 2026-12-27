package com.pureneko.vjrm.client;

import com.pureneko.vjrm.PortMachineRecipe;
import dev.emi.emi.api.*;
import dev.emi.emi.api.recipe.*;
import dev.emi.emi.api.stack.*;
import dev.emi.emi.api.forge.ForgeEmiStack;
import dev.emi.emi.api.widget.WidgetHolder;
import dev.emi.emi.api.render.EmiTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import java.util.*;

@EmiEntrypoint
public final class PortVerificationEmiPlugin implements EmiPlugin {
    public static EmiRecipe display;
    public void register(EmiRegistry registry){
        var category=new EmiRecipeCategory(new ResourceLocation("vjrm_verify","native"),EmiStack.of(Items.FURNACE));registry.addCategory(category);
        var r=registry.getRecipeManager().getAllRecipesFor(PortMachineRecipe.TYPE).get(0);
        display=new EmiRecipe(){
            public EmiRecipeCategory getCategory(){return category;}
            public ResourceLocation getId(){return r.getId();}
            public List<EmiIngredient> getInputs(){
                var inputs=new ArrayList<EmiIngredient>();
                inputs.add(EmiIngredient.of(r.input()));
                inputs.add(ForgeEmiStack.of(r.fluid()));
                for(var item:SourceSlotChecks.INPUTS)inputs.add(EmiStack.of(item));
                return inputs;
            }
            public List<EmiIngredient> getCatalysts(){return List.of(EmiStack.of(Items.COAL));}
            public List<EmiStack> getOutputs(){return List.of(EmiStack.of(r.result()));}
            public int getDisplayWidth(){return 200;}public int getDisplayHeight(){return 66;}
            public void addWidgets(WidgetHolder w){
                w.addDrawable(0,0,getDisplayWidth(),66,(g,x,y,d)->{g.fill(0,0,getDisplayWidth(),66,0xFF34445B);g.drawString(net.minecraft.client.Minecraft.getInstance().font,"Forge 1.20.1 EMI",4,5,0xFFFFFF,false);});
                w.addTexture(EmiTexture.EMPTY_ARROW,148,25);
                var inputs=getInputs();
                w.addSlot(inputs.get(0),5,25);
                w.addTank(inputs.get(1),25,20,18,30,1000);
                for(int i=2;i<inputs.size();i++)w.addSlot(inputs.get(i),5+20*i,25);
                w.addSlot(getCatalysts().get(0),125,25);
                w.addSlot(getOutputs().get(0),175,25).recipeContext(this);
            }
        };registry.addRecipe(display);
    }
}
