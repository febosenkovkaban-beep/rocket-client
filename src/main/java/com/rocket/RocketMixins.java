package com.rocket;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleManager;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayerEntity.class)
class MixinClientPlayer {
    @Inject(method = "tick", at = @At("HEAD"))
    private void rocket_onTick(CallbackInfo ci) {
        RocketClient.EVENT_BUS.post(TickEvent.INSTANCE);
    }
}

@Mixin(InGameHud.class)
class MixinInGameHud {
    @Inject(method = "render", at = @At("TAIL"))
    private void rocket_renderHud(DrawContext ctx, RenderTickCounter counter, CallbackInfo ci) {
        for (Module m : RocketClient.MODULE_MANAGER.modules) {
            if (m.enabled) m.onRenderHud(ctx, counter.getTickDelta(false));
        }
    }
}

@Mixin(ParticleManager.class)
class MixinParticleManager {
    @Inject(method = "addParticle(Lnet/minecraft/client/particle/Particle;)V",
            at = @At("HEAD"), cancellable = true)
    private void rocket_addParticle(Particle p, CallbackInfo ci) {
        NoRender nr = RocketClient.MODULE_MANAGER.get(NoRender.class);
        if (nr != null && nr.enabled && nr.particles) { ci.cancel(); return; }
        ParticleLimiter pl = RocketClient.MODULE_MANAGER.get(ParticleLimiter.class);
        if (pl != null && pl.enabled && pl.maxParticles <= 0) ci.cancel();
    }
}

@Mixin(WorldRenderer.class)
class MixinWorldRenderer {
    @Inject(method = "renderEntity", at = @At("HEAD"), cancellable = true)
    private void rocket_renderEntity(Entity entity, double camX, double camY, double camZ,
                                     float tickDelta, CallbackInfo ci) {
        EntityCulling ec = RocketClient.MODULE_MANAGER.get(EntityCulling.class);
        if (ec == null || !ec.enabled) return;
        double dx = entity.getX() - camX, dy = entity.getY() - camY, dz = entity.getZ() - camZ;
        if (dx*dx + dy*dy + dz*dz > ec.maxDistance * ec.maxDistance) ci.cancel();
    }
}
