package com.apexclient;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class ApexClient implements ClientModInitializer {
    public static final String MOD_ID = "apexclient";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final Minecraft MC = Minecraft.getInstance();
    private static final ModuleManager MODULES = new ModuleManager();
    private static final ApexConfig CONFIG = new ApexConfig();

    private KeyMapping openGuiKey;

    @Override
    public void onInitializeClient() {
        CONFIG.load();

        MODULES.register(new TargetModule());
        MODULES.register(new AimAssistModule());
        MODULES.register(new AutoClickerModule());
        MODULES.register(new ReachDisplayModule());
        MODULES.register(new HudModule());

        openGuiKey = KeyMappingHelper.registerKeyMapping(
            new KeyMapping(
                "key.apexclient.open_gui",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_RIGHT_SHIFT,
                KeyMapping.Category.MISC
            )
        );

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            MODULES.tick(client);
            if (openGuiKey.consumeClick() && client.screen == null) {
                client.setScreen(new ApexScreen());
            }
        });

        HudRenderCallback.EVENT.register((graphics, tickDelta) -> ApexHud.render(graphics));
        LOGGER.info("Apex Client initialized.");
    }

    public static Minecraft client() {
        return MC;
    }

    public static ModuleManager modules() {
        return MODULES;
    }

    public static ApexConfig config() {
        return CONFIG;
    }

    public static final class Setting<T> {
        private final String id;
        private final String name;
        private T value;

        public Setting(String id, String name, T defaultValue) {
            this.id = id;
            this.name = name;
            this.value = defaultValue;
        }

        public String id() { return id; }
        public String name() { return name; }
        public T get() { return value; }

        public void set(T value) {
            this.value = value;
            CONFIG.save();
        }

        public boolean boolValue() {
            return Boolean.TRUE.equals(value);
        }

        public int intValue() {
            return value instanceof Number n ? n.intValue() : 0;
        }

        public double doubleValue() {
            return value instanceof Number n ? n.doubleValue() : 0.0D;
        }
    }

    public static final class ApexConfig {
        private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
        private final Path file = FabricLoader.getInstance().getConfigDir()
            .resolve("apexclient.json");

        public boolean hudVisible = true;
        public double hudScale = 1.0D;

        public void save() {
            try {
                Files.createDirectories(file.getParent());
                try (Writer writer = Files.newBufferedWriter(file)) {
                    gson.toJson(this, writer);
                }
            } catch (Exception e) {
                LOGGER.error("Failed to save config", e);
            }
        }

        public void load() {
            if (!Files.exists(file)) {
                save();
                return;
            }

            try (Reader reader = Files.newBufferedReader(file)) {
                ApexConfig loaded = gson.fromJson(reader, ApexConfig.class);
                if (loaded != null) {
                    hudVisible = loaded.hudVisible;
                    hudScale = loaded.hudScale;
                }
            } catch (Exception e) {
                LOGGER.error("Failed to load config", e);
                save();
            }
        }
    }

    public enum Category {
        COMBAT, PLAYER, RENDER, HUD
    }

    public abstract static class Module {
        private final String id;
        private final String name;
        private final Category category;
        private boolean enabled;

        protected Module(String id, String name, Category category) {
            this.id = id;
            this.name = name;
            this.category = category;
        }

        public final String id() { return id; }
        public final String name() { return name; }
        public final Category category() { return category; }
        public final boolean enabled() { return enabled; }

        public final void toggle() {
            setEnabled(!enabled);
        }

        public final void setEnabled(boolean value) {
            if (enabled == value) return;
            enabled = value;
            if (enabled) onEnable();
            else onDisable();
            CONFIG.save();
        }

        protected void onEnable() {
            LOGGER.debug("Enabled module {}", id);
        }

        protected void onDisable() {
            LOGGER.debug("Disabled module {}", id);
        }

        protected abstract void onTick(Minecraft client);
    }

    public static final class ModuleManager {
        private final List<Module> modules = new ArrayList<>();

        public void register(Module module) {
            modules.add(module);
        }

        public void tick(Minecraft client) {
            for (Module module : modules) {
                if (module.enabled()) module.onTick(client);
            }
        }

        public List<Module> all() {
            return List.copyOf(modules);
        }

        public List<Module> category(Category category) {
            return modules.stream().filter(m -> m.category() == category).toList();
        }

        public Module byId(String id) {
            return modules.stream()
                .filter(m -> m.id().equals(id))
                .findFirst()
                .orElse(null);
        }
    }

    public static final class TargetModule extends Module {
        public final Setting<Double> range =
            new Setting<>("target_range", "Target Range", 6.0D);
        public final Setting<Double> fov =
            new Setting<>("target_fov", "Target FOV", 90.0D);
        public final Setting<Boolean> players =
            new Setting<>("target_players", "Players", true);
        public final Setting<Boolean> hostile =
            new Setting<>("target_hostile", "Hostile Mobs", true);
        public final Setting<Boolean> passive =
            new Setting<>("target_passive", "Passive Mobs", false);
        public final Setting<Boolean> invisible =
            new Setting<>("target_invisible", "Invisible", false);

        private LivingEntity currentTarget;

        public TargetModule() {
            super("target", "Target", Category.COMBAT);
        }

        @Override
        protected void onTick(Minecraft client) {
            currentTarget = findBestTarget(client);
        }

        public LivingEntity currentTarget() {
            return currentTarget;
        }

        public LivingEntity findBestTarget(Minecraft client) {
            LocalPlayer player = client.player;
            if (player == null || client.level == null) return null;

            double maxRange = Math.max(1.0D, range.get());
            double maxFov = Math.max(1.0D, Math.min(360.0D, fov.get()));
            AABB box = player.getBoundingBox().inflate(maxRange);

            List<LivingEntity> candidates = client.level.getEntitiesOfClass(
                LivingEntity.class,
                box,
                entity -> valid(entity, player, maxRange, maxFov)
            );

            return candidates.stream()
                .min(Comparator.comparingDouble(player::distanceTo))
                .orElse(null);
        }

        private boolean valid(
            LivingEntity entity,
            LocalPlayer player,
            double maxRange,
            double maxFov
        ) {
            if (entity == player || !entity.isAlive()) return false;
            if (!invisible.get() && entity.isInvisible()) return false;
            if (player.distanceTo(entity) > maxRange) return false;

            if (entity instanceof Player) {
                return players.get() && withinFov(player, entity, maxFov);
            }

            if (!hostile.get() && !passive.get()) return false;
            return withinFov(player, entity, maxFov);
        }

        private boolean withinFov(LocalPlayer player, Entity entity, double fov) {
            Vec3 view = player.getViewVector(1.0F).normalize();
            Vec3 direction =
                entity.getEyePosition().subtract(player.getEyePosition()).normalize();

            double dot = Math.max(-1.0D, Math.min(1.0D, view.dot(direction)));
            double angle = Math.toDegrees(Math.acos(dot));
            return angle <= fov * 0.5D;
        }
    }

    public static final class AimAssistModule extends Module {
        public final Setting<Double> strength =
            new Setting<>("aim_strength", "Strength", 0.35D);
        public final Setting<Double> maxDistance =
            new Setting<>("aim_distance", "Distance", 6.0D);
        public final Setting<Boolean> requireAttackKey =
            new Setting<>("aim_attack_only", "Attack Key Only", true);

        public AimAssistModule() {
            super("aim_assist", "Aim Assist", Category.COMBAT);
        }

        @Override
        protected void onTick(Minecraft client) {
            LocalPlayer player = client.player;
            TargetModule targetModule = (TargetModule) MODULES.byId("target");

            if (player == null || targetModule == null) return;
            if (requireAttackKey.get() && !client.options.keyAttack.isDown()) return;

            LivingEntity target = targetModule.currentTarget();
            if (target == null || player.distanceTo(target) > maxDistance.get()) return;

            Vec3 delta = target.getEyePosition().subtract(player.getEyePosition());
            double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);

            float targetYaw =
                (float)(Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0D);
            float targetPitch =
                (float)(-Math.toDegrees(Math.atan2(delta.y, horizontal)));

            float factor = (float)Math.max(0.0D, Math.min(1.0D, strength.get()));
            float yaw = player.getYRot();
            float pitch = player.getXRot();

            player.setYRot(yaw + wrapDegrees(targetYaw - yaw) * factor);
            player.setXRot(pitch + (targetPitch - pitch) * factor);
            player.setYHeadRot(player.getYRot());
        }

        private float wrapDegrees(float value) {
            float result = value % 360.0F;
            if (result >= 180.0F) result -= 360.0F;
            if (result < -180.0F) result += 360.0F;
            return result;
        }
    }

    public static final class AutoClickerModule extends Module {
        public final Setting<Integer> cps =
            new Setting<>("cps", "CPS", 10);
        public final Setting<Boolean> attackOnly =
            new Setting<>("attack_only", "Attack Key Only", true);

        private long nextClickAt;

        public AutoClickerModule() {
            super("auto_clicker", "Auto Clicker", Category.COMBAT);
        }

        @Override
        protected void onEnable() {
            nextClickAt = 0L;
            super.onEnable();
        }

        @Override
        protected void onTick(Minecraft client) {
            if (client.player == null || client.screen != null) return;
            if (attackOnly.get() && !client.options.keyAttack.isDown()) return;

            int safeCps = Math.max(1, Math.min(30, cps.get()));
            long interval = Math.max(1L, 1000L / safeCps);
            long now = System.currentTimeMillis();

            if (now < nextClickAt) return;
            nextClickAt = now + interval;

            client.options.keyAttack.setDown(true);
            client.startAttack();
        }

        @Override
        protected void onDisable() {
            MC.options.keyAttack.setDown(false);
            super.onDisable();
        }
    }

    public static final class ReachDisplayModule extends Module {
        public final Setting<Boolean> showCrosshairDistance =
            new Setting<>("reach_crosshair", "Show Crosshair Distance", true);
        public final Setting<Double> maxRayDistance =
            new Setting<>("reach_ray", "Ray Distance", 12.0D);

        private double lastDistance;

        public ReachDisplayModule() {
            super("reach_display", "Reach Display", Category.RENDER);
        }

        @Override
        protected void onTick(Minecraft client) {
            if (client.player == null || client.level == null) {
                lastDistance = 0.0D;
                return;
            }

            HitResult hit = client.player.pick(maxRayDistance.get(), 1.0F, false);

            if (hit != null && hit.getType() != HitResult.Type.MISS) {
                lastDistance =
                    client.player.getEyePosition().distanceTo(hit.getLocation());
            } else {
                lastDistance = 0.0D;
            }
        }

        public double lastDistance() {
            return lastDistance;
        }
    }

    public static final class HudModule extends Module {
        public final Setting<Boolean> showModules =
            new Setting<>("hud_modules", "Show Modules", true);
        public final Setting<Boolean> showTarget =
            new Setting<>("hud_target", "Show Target", true);

        public HudModule() {
            super("hud", "HUD", Category.HUD);
        }

        @Override
        protected void onTick(Minecraft client) {
            CONFIG.hudVisible = enabled();
        }
    }

    public static final class ApexHud {
        private ApexHud() {}

        public static void render(GuiGraphics graphics) {
            if (!CONFIG.hudVisible || MC.player == null || MC.screen != null) return;

            int x = 8;
            int y = 8;
            int line = 12;

            graphics.drawString(MC.font, "Apex Client", x, y, 0xFFFFFFFF);
            y += line;

            HudModule hud = (HudModule) MODULES.byId("hud");

            if (hud != null && hud.showModules.get()) {
                for (Module module : MODULES.all()) {
                    if (module.enabled() && module != hud) {
                        graphics.drawString(
                            MC.font, module.name(), x, y, 0xFFFFFFFF
                        );
                        y += line;
                    }
                }
            }

            TargetModule target = (TargetModule) MODULES.byId("target");

            if (hud != null && hud.showTarget.get()
                && target != null && target.currentTarget() != null) {
                graphics.drawString(
                    MC.font,
                    "Target: " + target.currentTarget().getName().getString(),
                    x, y, 0xFFFFFFFF
                );
                y += line;
            }

            ReachDisplayModule reach =
                (ReachDisplayModule) MODULES.byId("reach_display");

            if (reach != null && reach.enabled()
                && reach.showCrosshairDistance.get()) {
                graphics.drawString(
                    MC.font,
                    String.format(Locale.ROOT, "Reach: %.2f", reach.lastDistance()),
                    x, y, 0xFFFFFFFF
                );
            }
        }
    }

    public static final class ApexScreen extends Screen {
        private int selectedCategory;

        public ApexScreen() {
            super(Component.literal("Apex Client"));
        }

        @Override
        public void render(
            GuiGraphics graphics,
            int mouseX,
            int mouseY,
            float delta
        ) {
            renderBackground(graphics);

            int left = 30;
            int top = 25;

            graphics.drawString(MC.font, "Apex Client", left, top, 0xFFFFFFFF);

            int categoryY = top + 22;
            Category[] categories = Category.values();

            for (int i = 0; i < categories.length; i++) {
                int color =
                    i == selectedCategory ? 0xFFFFFFFF : 0xFFAAAAAA;

                graphics.drawString(
                    MC.font,
                    categories[i].name(),
                    left + i * 75,
                    categoryY,
                    color
                );
            }

            int moduleY = categoryY + 24;

            for (Module module :
                MODULES.category(categories[selectedCategory])) {

                int color =
                    module.enabled() ? 0xFF55FF55 : 0xFFFFFFFF;

                graphics.drawString(
                    MC.font,
                    (module.enabled() ? "[ON] " : "[OFF] ")
                        + module.name(),
                    left,
                    moduleY,
                    color
                );

                moduleY += 16;
            }

            graphics.drawString(
                MC.font,
                "Right Shift: open/close",
                left,
                height - 22,
                0xFFAAAAAA
            );

            super.render(graphics, mouseX, mouseY, delta);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            int left = 30;
            int categoryY = 47;

            if (mouseY >= categoryY - 5 && mouseY <= categoryY + 12) {
                int index = (int)((mouseX - left) / 75.0D);

                if (index >= 0 && index < Category.values().length) {
                    selectedCategory = index;
                    return true;
                }
            }

            int moduleY = categoryY + 24;

            for (Module module :
                MODULES.category(Category.values()[selectedCategory])) {

                if (mouseX >= left && mouseX <= left + 180
                    && mouseY >= moduleY - 4
                    && mouseY <= moduleY + 12) {
                    module.toggle();
                    return true;
                }

                moduleY += 16;
            }

            return super.mouseClicked(mouseX, mouseY, button);
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }
    }
}
