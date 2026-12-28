package de.jakob.lotm.story.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import de.jakob.lotm.LOTMCraft;
import de.jakob.lotm.story.network.StoryView;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.material.FogType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

import java.util.HashMap;
import java.util.Map;

@EventBusSubscriber(modid = LOTMCraft.MOD_ID, value = Dist.CLIENT)
public final class StoryAmbience {

    private static final Map<String, ParticleOptions> PARTICLES = new HashMap<>();
    private static final int FADE = 10; // blocks over which an area fades in at its edge
    private static final ResourceLocation VIGNETTE = ResourceLocation.withDefaultNamespace("textures/misc/vignette.png");
    private static int ticks;

    private static float fogWeight, fogStart, fogEnd, fogColorWeight, fogR, fogG, fogB;
    private static float tDarkness, tVignette, tTint;
    private static int tintColor;
    private static float darkness, vignette, tint;
    private static float shownFogWeight;

    private StoryAmbience() {}

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        fogWeight = 0;
        fogColorWeight = 0;
        tDarkness = 0;
        tVignette = 0;
        tTint = 0;
        if (player == null || level == null) {
            darkness = vignette = tint = shownFogWeight = 0;
            return;
        }
        if (!mc.isPaused()) {
            ticks++;
            String dim = level.dimension().location().toString();
            RandomSource random = level.getRandom();
            for (int pass = 0; pass < 2; pass++) {
                for (StoryView.AreaView area : StoryClient.view().areas()) {
                    if (area.global() != (pass == 0)) continue;
                    float strength;
                    if (area.global()) {
                        strength = 1;
                    } else {
                        if (!area.dimension().equals(dim)) continue;
                        double d = Math.sqrt(Mth.square(player.getX() - area.x()) + Mth.square(player.getZ() - area.z()));
                        if (d > area.radius() + FADE) continue;
                        strength = Mth.clamp((float) ((area.radius() + FADE - d) / (2 * FADE)), 0f, 1f);
                    }
                    mix(area, strength);
                    boolean inside = area.global()
                            || Mth.square(player.getX() - area.x()) + Mth.square(player.getZ() - area.z()) <= area.radius() * area.radius();
                    if (!inside) continue;
                    for (StoryView.ParticleView p : area.particles()) spawnParticles(level, player, area, p, random);
                    if (!area.sound().isEmpty() && area.soundInterval() > 0 && ticks % area.soundInterval() == 0) {
                        ResourceLocation id = ResourceLocation.tryParse(area.sound());
                        if (id != null) {
                            level.playLocalSound(player.getX(), player.getY(), player.getZ(), SoundEvent.createVariableRangeEvent(id),
                                    SoundSource.AMBIENT, area.soundVolume(), area.soundPitch(), false);
                        }
                    }
                }
            }
        }
        darkness += (tDarkness - darkness) * 0.06f;
        vignette += (tVignette - vignette) * 0.06f;
        tint += (tTint - tint) * 0.06f;
        shownFogWeight += (fogWeight - shownFogWeight) * 0.15f;
    }

    /** Blends one source into this tick's targets with the given strength (0..1). Unset values (-1) are skipped. */
    private static void mix(StoryView.AreaView a, float s) {
        if (s <= 0) return;
        if (a.darkness() >= 0) tDarkness = Mth.lerp(s, tDarkness, a.darkness());
        if (a.vignette() >= 0) tVignette = Mth.lerp(s, tVignette, a.vignette());
        if (a.tint() >= 0 && a.tintStrength() >= 0) {
            tintColor = tTint <= 0 ? a.tint() : lerpColor(s, tintColor, a.tint());
            tTint = Mth.lerp(s, tTint, a.tintStrength());
        }
        if (a.fogEnd() > 0) {
            if (fogWeight <= 0) {
                fogStart = a.fogStart();
                fogEnd = a.fogEnd();
            } else {
                fogStart = Mth.lerp(s, fogStart, a.fogStart());
                fogEnd = Mth.lerp(s, fogEnd, a.fogEnd());
            }
            fogWeight = Math.max(fogWeight, s);
            if (a.fogColor() >= 0) {
                float r = ((a.fogColor() >> 16) & 0xFF) / 255f, g = ((a.fogColor() >> 8) & 0xFF) / 255f, b = (a.fogColor() & 0xFF) / 255f;
                if (fogColorWeight <= 0) {
                    fogR = r;
                    fogG = g;
                    fogB = b;
                    fogColorWeight = s * a.fogColorStrength();
                } else {
                    fogR = Mth.lerp(s, fogR, r);
                    fogG = Mth.lerp(s, fogG, g);
                    fogB = Mth.lerp(s, fogB, b);
                    fogColorWeight = Mth.lerp(s, fogColorWeight, a.fogColorStrength());
                }
            }
        }
    }

    private static int lerpColor(float t, int a, int b) {
        int r = (int) Mth.lerp(t, (a >> 16) & 0xFF, (b >> 16) & 0xFF);
        int g = (int) Mth.lerp(t, (a >> 8) & 0xFF, (b >> 8) & 0xFF);
        int bl = (int) Mth.lerp(t, a & 0xFF, b & 0xFF);
        return (r << 16) | (g << 8) | bl;
    }

    private static void spawnParticles(ClientLevel level, LocalPlayer player, StoryView.AreaView area, StoryView.ParticleView p, RandomSource random) {
        ParticleOptions options = PARTICLES.computeIfAbsent(p.type(), id -> {
            ResourceLocation rl = ResourceLocation.tryParse(id);
            return rl != null && BuiltInRegistries.PARTICLE_TYPE.get(rl) instanceof SimpleParticleType simple ? simple : null;
        });
        if (options == null) return;
        for (int i = 0; i < p.density(); i++) {
            double x = player.getX() + (random.nextDouble() * 2 - 1) * p.spread();
            double z = player.getZ() + (random.nextDouble() * 2 - 1) * p.spread();
            double y = player.getY() + random.nextDouble() * p.spread() * 0.6 - 1;
            if (!area.global() && Mth.square(x - area.x()) + Mth.square(z - area.z()) > area.radius() * area.radius()) continue;
            boolean excluded = false;
            for (StoryView.ExcludeView e : area.exclude()) {
                if (Mth.square(x - e.x()) + Mth.square(z - e.z()) <= e.radius() * e.radius()) { excluded = true; break; }
            }
            if (excluded) continue;
            level.addParticle(options, x, y, z, (random.nextDouble() - 0.5) * 0.02, -p.fall(), (random.nextDouble() - 0.5) * 0.02);
        }
    }

    @SubscribeEvent
    public static void onRenderFog(ViewportEvent.RenderFog event) {
        float w = shownFogWeight;
        if (w <= 0.001f || event.getType() != FogType.NONE) return;
        event.setNearPlaneDistance(Mth.lerp(w, event.getNearPlaneDistance(), Math.min(fogStart, event.getNearPlaneDistance())));
        event.setFarPlaneDistance(Mth.lerp(w, event.getFarPlaneDistance(), Math.min(fogEnd, event.getFarPlaneDistance())));
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onFogColor(ViewportEvent.ComputeFogColor event) {
        float w = Math.min(shownFogWeight, fogColorWeight);
        if (w <= 0.001f) return;
        event.setRed(Mth.lerp(w, event.getRed(), fogR));
        event.setGreen(Mth.lerp(w, event.getGreen(), fogG));
        event.setBlue(Mth.lerp(w, event.getBlue(), fogB));
    }

    public static void renderOverlay(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        int w = g.guiWidth(), h = g.guiHeight();
        RenderSystem.depthMask(false);
        if (tint > 0.004f) g.fill(0, 0, w, h, (Math.round(Mth.clamp(tint, 0, 0.9f) * 255) << 24) | (tintColor & 0xFFFFFF));
        if (darkness > 0.004f) g.fill(0, 0, w, h, Math.round(Mth.clamp(darkness, 0, 0.9f) * 255) << 24);
        RenderSystem.depthMask(true);
        if (vignette > 0.004f) {
            float v = Mth.clamp(vignette, 0, 1);
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE_MINUS_SRC_COLOR,
                    GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO);
            g.setColor(v, v, v, 1f);
            g.blit(VIGNETTE, 0, 0, -90, 0f, 0f, w, h, w, h);
            g.setColor(1f, 1f, 1f, 1f);
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
        }
    }
}
