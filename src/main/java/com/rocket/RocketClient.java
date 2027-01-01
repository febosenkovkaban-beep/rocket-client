package com.rocket;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.option.GraphicsMode;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public class RocketClient implements ClientModInitializer {
    public static final EventBus EVENT_BUS = new EventBus();
    public static final ModuleManager MODULE_MANAGER = new ModuleManager();
    public static final TargetManager TARGET = new TargetManager();

    @Override
    public void onInitializeClient() {
        MODULE_MANAGER.init();
        EVENT_BUS.subscribe(TickEvent.class, e -> MODULE_MANAGER.onTick());
        WorldRenderEvents.LAST.register(ctx -> {
            for (Module m : MODULE_MANAGER.modules) {
                if (m.enabled) m.onRenderWorld(ctx);
            }
        });
        System.out.println("[ROCKET] Client initialized for 1.21.4");
    }
}

class TickEvent {
    public static final TickEvent INSTANCE = new TickEvent();
}

class EventBus {
    private final Map<Class<?>, List<Consumer<Object>>> listeners = new HashMap<>();

    @SuppressWarnings("unchecked")
    public <T> void subscribe(Class<T> type, Consumer<T> handler) {
        listeners.computeIfAbsent(type, k -> new ArrayList<>()).add((Consumer<Object>) handler);
    }

    public void post(Object event) {
        List<Consumer<Object>> list = listeners.get(event.getClass());
        if (list == null) return;
        for (Consumer<Object> c : list) c.accept(event);
    }
}

class TargetManager {
    public LivingEntity currentTarget;
    public long lastAttackTime = 0;

    public void setTarget(LivingEntity target) {
        currentTarget = target;
        if (target != null) lastAttackTime = System.currentTimeMillis();
    }

    public void clear() {
        currentTarget = null;
    }
}

enum Category {
    COMBAT, VISUAL, OPTIMIZATION, MOVEMENT, EXPLOIT, MISC
}

abstract class Module {
    public final String name;
    public final Category category;
    public boolean enabled = false;
    protected final MinecraftClient mc = MinecraftClient.getInstance();

    public Module(String name, Category category) {
        this.name = name;
        this.category = category;
    }

    public void toggle() {
        enabled = !enabled;
        if (enabled) onEnable(); else onDisable();
    }

    public void onEnable() {}
    public void onDisable() {}
    public void onTick() {}
    public void onRenderWorld(Object ctx) {}
    public void onRenderHud(DrawContext ctx, float tickDelta) {}
}

class ModuleManager {
    public final List<Module> modules = new ArrayList<>();

    public void init() {
        modules.add(new KillAura());
        modules.add(new TargetESP());
        modules.add(new TargetHUD());
        modules.add(new ESP());
        modules.add(new FpsBoost());
        modules.add(new NoRender());
        modules.add(new EntityCulling());
        modules.add(new ParticleLimiter());
        modules.add(new FastRender());
        modules.add(new LowGraphics());
        modules.add(new DynamicFov());
        modules.forEach(m -> m.enabled = true);
    }

    @SuppressWarnings("unchecked")
    public <T extends Module> T get(Class<T> clazz) {
        for (Module m : modules) if (clazz.isInstance(m)) return clazz.cast(m);
        return null;
    }

    public void onTick() {
        for (Module m : modules) if (m.enabled) m.onTick();
    }
}

class KillAura extends Module {
    public double range = 4.2;
    public int cps = 8;
    private long lastAttack = 0;

    public KillAura() { super("KillAura", Category.COMBAT); }

    @Override
    public void onTick() {
        if (mc.player == null || mc.world == null) return;
        LivingEntity target = findTarget();
        RocketClient.TARGET.setTarget(target);
        if (target == null) return;
        long now = System.currentTimeMillis();
        if (now - lastAttack < 1000 / cps) return;
        if (mc.player.getAttackCooldownProgress(0.5f) < 0.9f) return;
        mc.player.attack(target);
        mc.player.swingHand(Hand.MAIN_HAND);
        lastAttack = now;
    }

    private LivingEntity findTarget() {
        LivingEntity best = null;
        double bestDist = range;
        for (var e : mc.world.getEntities()) {
            if (!(e instanceof LivingEntity le)) continue;
            if (le == mc.player || le.isDead() || le.getHealth() <= 0) continue;
            if (le instanceof PlayerEntity pe && pe.isCreative()) continue;
            double d = mc.player.distanceTo(le);
            if (d < bestDist) { bestDist = d; best = le; }
        }
        return best;
    }
}

class TargetESP extends Module {
    public int color = 0xFF3B3B;
    public float radius = 0.6f;
    public boolean pulse = true;

    public TargetESP() { super("TargetESP", Category.VISUAL); }

    @Override
    public void onRenderWorld(Object ctxObj) {
        if (!(ctxObj instanceof net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext ctx)) return;
        LivingEntity t = RocketClient.TARGET.currentTarget;
        if (t == null || t.isDead()) return;
        long age = System.currentTimeMillis() - RocketClient.TARGET.lastAttackTime;
        if (age > 1000) return;
        float r = radius;
        if (pulse) r *= 1f + 0.15f * (float)Math.sin(System.currentTimeMillis() / 200.0);
        MatrixStack ms = ctx.matrixStack();
        Matrix4f mat = ms.peek().getPositionMatrix();
        VertexConsumer vc = ctx.consumers().getBuffer(RenderLayer.getLines());
        Vec3d p = t.getPos();
        float cr = ((color >> 16) & 0xFF) / 255f;
        float cg = ((color >> 8) & 0xFF) / 255f;
        float cb = (color & 0xFF) / 255f;
        int seg = 48;
        for (int i = 0; i < seg; i++) {
            double a1 = 2 * Math.PI * i / seg;
            double a2 = 2 * Math.PI * (i + 1) / seg;
            vc.vertex(mat, (float)(p.x + Math.cos(a1) * r), (float)(p.y + 0.05),
                         (float)(p.z + Math.sin(a1) * r)).color(cr, cg, cb, 1f).normal(0, 1, 0).next();
            vc.vertex(mat, (float)(p.x + Math.cos(a2) * r), (float)(p.y + 0.05),
                         (float)(p.z + Math.sin(a2) * r)).color(cr, cg, cb, 1f).normal(0, 1, 0).next();
        }
    }
}

class ESP extends Module {
    public ESP() { super("ESP", Category.VISUAL); }

    @Override
    public void onRenderWorld(Object ctxObj) {
        if (!(ctxObj instanceof net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext ctx)) return;
        if (mc.world == null) return;
        MatrixStack ms = ctx.matrixStack();
        VertexConsumer vc = ctx.consumers().getBuffer(RenderLayer.getLines());
        Vec3d cam = ctx.camera().getPos();
        for (var e : mc.world.getEntities()) {
            if (!(e instanceof LivingEntity le) || le == mc.player || le.isDead()) continue;
            Box box = le.getBoundingBox().offset(-cam.x, -cam.y, -cam.z);
            float r = 1f;
            float g = le instanceof PlayerEntity ? 0f : 1f;
            WorldRenderer.drawBox(ms, vc, box, r, g, 0f, 1f);
        }
    }
}

class TargetHUD extends Module {
    public int x = 10, y = 10;

    public TargetHUD() { super("TargetHUD", Category.VISUAL); }

    @Override
    public void onRenderHud(DrawContext ctx, float tickDelta) {
        LivingEntity t = RocketClient.TARGET.currentTarget;
        if (t == null || t.isDead()) return;
        long age = System.currentTimeMillis() - RocketClient.TARGET.lastAttackTime;
        float alpha = 1f - Math.min(1f, age / 400f);
        if (alpha <= 0) return;
        int w = 160, h = 52;
        ctx.fill(x, y, x + w, y + h, applyAlpha(0xCC1A1A1A, alpha));
        ctx.drawTextWithShadow(mc.textRenderer, t.getName().getString(),
            x + 8, y + 6, applyAlpha(0xFFFFFF, alpha));
        float hp = t.getHealth(), max = t.getMaxHealth();
        float ratio = Math.min(1f, hp / max);
        int barW = w - 16;
        ctx.fill(x + 8, y + 22, x + 8 + barW, y + 28, applyAlpha(0x33000000, alpha));
        int barColor = ratio > 0.5f ? 0x22C55E : ratio > 0.25f ? 0xEAB308 : 0xEF4444;
        ctx.fill(x + 8, y + 22, x + 8 + (int)(barW * ratio), y + 28, applyAlpha(barColor, alpha));
        ctx.drawTextWithShadow(mc.textRenderer,
            String.format("%.1f", hp), x + 8, y + 32, applyAlpha(0xFFFFFF, alpha));
        int ax = x + 8;
        for (ItemStack s : t.getArmorItems()) {
            if (!s.isEmpty()) { ctx.drawItem(s, ax, y + 34); ax += 18; }
        }
    }

    private int applyAlpha(int color, float alpha) {
        int a = (int) (((color >> 24) & 0xFF) * alpha);
        return (a << 24) | (color & 0x00FFFFFF);
    }
}

class FpsBoost extends Module {
    public boolean disableClouds = true;
    public boolean disableVignette = true;
    public boolean fastLeaves = true;

    public FpsBoost() { super("FpsBoost", Category.OPTIMIZATION); }

    @Override public void onEnable() {
        if (mc.options == null) return;
        if (disableClouds) mc.options.getCloudRenderMode().setValue(CloudRenderMode.OFF);
        if (disableVignette) mc.options.getVignette().setValue(false);
        if (fastLeaves) mc.options.getGraphicsMode().setValue(GraphicsMode.FAST);
    }

    @Override public void onDisable() {
        if (mc.options == null) return;
        if (disableClouds) mc.options.getCloudRenderMode().setValue(CloudRenderMode.FANCY);
        if (disableVignette) mc.options.getVignette().setValue(true);
        if (fastLeaves) mc.options.getGraphicsMode().setValue(GraphicsMode.FANCY);
    }
}

class NoRender extends Module {
    public boolean particles = true;
    public boolean weather = true;
    public boolean fire = true;
    public boolean hurtCam = true;
    public NoRender() { super("NoRender", Category.OPTIMIZATION); }
}

class EntityCulling extends Module {
    public double maxDistance = 48.0;
    public boolean behindWalls = true;
    public EntityCulling() { super("EntityCulling", Category.OPTIMIZATION); }
}

class ParticleLimiter extends Module {
    public int maxParticles = 200;
    public ParticleLimiter() { super("ParticleLimiter", Category.OPTIMIZATION); }
}

class FastRender extends Module {
    public boolean noDynamicFov = true;
    public FastRender() { super("FastRender", Category.OPTIMIZATION); }

    @Override public void onEnable() {
        if (noDynamicFov && mc.options != null) mc.options.getFovEffectScale().setValue(0.0);
    }

    @Override public void onDisable() {
        if (noDynamicFov && mc.options != null) mc.options.getFovEffectScale().setValue(1.0);
    }
}

class LowGraphics extends Module {
    public LowGraphics() { super("LowGraphics", Category.OPTIMIZATION); }

    @Override public void onEnable() {
        if (mc.options != null) {
            mc.options.getGraphicsMode().setValue(GraphicsMode.FAST);
            mc.options.getBiomeBlendRadius().setValue(0);
            mc.options.getEntityShadows().setValue(false);
        }
    }

    @Override public void onDisable() {
        if (mc.options != null) {
            mc.options.getGraphicsMode().setValue(GraphicsMode.FANCY);
            mc.options.getBiomeBlendRadius().setValue(2);
            mc.options.getEntityShadows().setValue(true);
        }
    }
}

class DynamicFov extends Module {
    public DynamicFov() { super("DynamicFov", Category.OPTIMIZATION); }

    @Override public void onEnable() {
        if (mc.options != null) mc.options.getFovEffectScale().setValue(0.0);
    }

    @Override public void onDisable() {
        if (mc.options != null) mc.options.getFovEffectScale().setValue(1.0);
    }
}
