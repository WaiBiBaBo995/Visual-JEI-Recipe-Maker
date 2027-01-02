package com.pureneko.vjrm.client;
import net.minecraft.client.Minecraft;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
public final class VjrmClientEvents {
    private static boolean toggleHeld,cleanedLocal;
    public static void register(){
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(mc->cleanLocal());
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            RecipeSources.tick();DatapackManagementClient.tick();
            if(!cleanedLocal&&Minecraft.getInstance().level!=null){cleanedLocal=true;cleanLocal();}if(mc.gui.screen()==null)toggleHeld=false;
            while(VjrmKeybinds.OPEN.consumeClick())if(mc.level!=null)mc.gui.setScreen(new RecipeEditorScreen());
            while(VjrmKeybinds.COPY_BUTTON.consumeClick())toggle();
        });
        ScreenEvents.AFTER_INIT.register((mc,screen,width,height)->{
            ScreenKeyboardEvents.allowKeyPress(screen).register((s,event)->{
                if(s instanceof net.minecraft.client.gui.screens.options.controls.KeyBindsScreen||s.getFocused() instanceof net.minecraft.client.gui.components.EditBox||s.getFocused() instanceof JsonEditBox)return true;
                if(VjrmKeybinds.COPY_BUTTON.matches(event)){if(!toggleHeld){toggleHeld=true;toggle();}return false;}return true;
            });
            ScreenKeyboardEvents.afterKeyRelease(screen).register((s,event)->{if(VjrmKeybinds.COPY_BUTTON.matches(event))toggleHeld=false;});
        });
    }
    private static void cleanLocal(){
        try{DatapackManagementClient.local().cleanup(VjrmClientConfig.BACKUP_RETENTION_DAYS.get());}
        catch(Exception ex){com.mojang.logging.LogUtils.getLogger().error("Failed to clean local VJRM backups",ex);}
    }
    private static void toggle(){
        VjrmClientConfig.toggle();var player=Minecraft.getInstance().player;
        if(player!=null)player.sendOverlayMessage(net.minecraft.network.chat.Component.translatable(VjrmClientConfig.copyButton()?"vjrm.copy_button.on":"vjrm.copy_button.off"));
    }
}
