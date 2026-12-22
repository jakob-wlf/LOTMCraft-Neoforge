package de.jakob.lotm.util.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
public abstract class TitleScaleMixin {
    @Unique
    private static final float lotm$HORIZONTAL_PADDING = 50.0F;

    @Shadow private Component title;
    @Shadow private Component subtitle;

    @Inject(method = "renderTitle(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;scale(FFF)V", ordinal = 0, shift = At.Shift.AFTER))
    private void lotm$scaleTitleToFit(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (title == null || !lotm$isNormalTitle(title)) return;
        lotm$applyFitScale(graphics, title, 4.0F);
    }

    @Inject(method = "renderTitle(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;scale(FFF)V", ordinal = 1, shift = At.Shift.AFTER))
    private void lotm$scaleSubtitleToFit(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (subtitle == null) return;
        lotm$applyFitScale(graphics, subtitle, 2.0F);
    }

    @Unique
    private static void lotm$applyFitScale(GuiGraphics graphics, Component text, float vanillaScale) {
        float width = Minecraft.getInstance().font.width(text) * vanillaScale + lotm$HORIZONTAL_PADDING;
        int guiWidth = graphics.guiWidth();
        if (width <= guiWidth || guiWidth <= 0) return;
        float scale = guiWidth / width;
        graphics.pose().scale(scale, scale, 1.0F);
    }

    @Unique
    private static boolean lotm$isNormalTitle(Component component) {
        String text = component.getString();
        if (text.isEmpty()) return true;
        char first = text.charAt(0);
        return !(first >= '\uE000' && first <= '\uF8FF' && text.length() <= 2);
    }
}
