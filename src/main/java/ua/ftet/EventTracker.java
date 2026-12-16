package ua.ftet;

import com.google.gson.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.*;

public class EventTracker implements ClientModInitializer {

    record Rule(String name, Pattern pattern, int color) {}
    static class Mark {
        String name; double x, y, z; int color; long expires;
    }

    static final List<Rule> RULES = new ArrayList<>();
    static final List<Mark> MARKS = new CopyOnWriteArrayList<>();
    static long ttlMs = 10 * 60 * 1000;
    static double hideDistance = 6;

    @Override
    public void onInitializeClient() {
        loadConfig();

        // Повідомлення сервера з'являються тут (системні/ігрові)
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) handle(message.getString());
        });
        // Деякі сервери шлють як звичайний чат
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, ts) -> handle(message.getString()));

        HudElementRegistry.attachElementAfter(
                VanillaHudElements.MISC_OVERLAYS,
                Identifier.fromNamespaceAndPath("ftet", "marks"),
                (graphics, tick) -> render(graphics));
    }

    static void handle(String text) {
        for (Rule r : RULES) {
            Matcher m = r.pattern().matcher(text);
            if (!m.find()) continue;
            try {
                Mark mk = new Mark();
                mk.name = r.name();
                mk.color = r.color();
                mk.x = Double.parseDouble(m.group("x"));
                mk.z = Double.parseDouble(m.group("z"));
                Minecraft mc = Minecraft.getInstance();
                double y = mc.player != null ? mc.player.getY() : 64;
                try { String ys = m.group("y"); if (ys != null) y = Double.parseDouble(ys); } catch (IllegalArgumentException ignored) {}
                mk.y = y;
                mk.expires = System.currentTimeMillis() + ttlMs;
                MARKS.removeIf(o -> o.name.equals(mk.name) && Math.abs(o.x - mk.x) < 3 && Math.abs(o.z - mk.z) < 3);
                MARKS.add(mk);
            } catch (Exception ignored) {}
            return;
        }
    }

    static void render(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || MARKS.isEmpty()) return;

        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        Vec3 eye = mc.player.getEyePosition();
        double yaw = Math.toRadians(mc.player.getYRot());
        double pitch = Math.toRadians(mc.player.getXRot());
        double fovY = Math.toRadians(mc.options.fov().get());
        double scale = (h / 2.0) / Math.tan(fovY / 2.0);

        Vec3 f = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
        Vec3 r = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vec3 u = r.cross(f);

        long now = System.currentTimeMillis();
        for (Mark mk : MARKS) {
            if (now > mk.expires) { MARKS.remove(mk); continue; }
            Vec3 d = new Vec3(mk.x + 0.5, mk.y, mk.z + 0.5).subtract(eye);
            double dist = d.length();
            if (dist < hideDistance) { MARKS.remove(mk); continue; }

            double cx = d.dot(r), cy = d.dot(u), cz = d.dot(f);
            double sx, sy;
            if (cz > 0.01) {
                sx = w / 2.0 + cx / cz * scale;
                sy = h / 2.0 - cy / cz * scale;
            } else { // позаду — притиснути до краю у бік повороту
                sx = w / 2.0 + (cx >= 0 ? 1 : -1) * w;
                sy = h / 2.0 - cy * 50;
            }
            int m = 14;
            sx = Math.max(m, Math.min(w - m, sx));
            sy = Math.max(m, Math.min(h - m, sy));

            String label = mk.name + " " + (int) dist + "м";
            int tw = mc.font.width(label);
            int x = (int) sx - tw / 2;
            int y = (int) sy;
            g.text(mc.font, "◆", (int) sx - 3, y - 10, mk.color, true);
            g.text(mc.font, label, Math.max(2, Math.min(w - tw - 2, x)), y, mk.color, true);
        }
    }

    static void loadConfig() {
        Path p = FabricLoader.getInstance().getConfigDir().resolve("funtime_event_tracker.json");
        try {
            if (!Files.exists(p)) Files.writeString(p, defaultConfig());
            JsonObject o = JsonParser.parseString(Files.readString(p)).getAsJsonObject();
            ttlMs = o.get("ttlSeconds").getAsLong() * 1000;
            hideDistance = o.get("hideDistance").getAsDouble();
            RULES.clear();
            for (JsonElement e : o.getAsJsonArray("events")) {
                JsonObject ev = e.getAsJsonObject();
                RULES.add(new Rule(ev.get("name").getAsString(),
                        Pattern.compile(ev.get("regex").getAsString()),
                        (int) Long.parseLong(ev.get("color").getAsString().replace("#", ""), 16) | 0xFF000000));
            }
        } catch (Exception ex) { ex.printStackTrace(); }
    }

    // Регекс МАЄ містити групи (?<x>..) (?<z>..), а (?<y>..) — за бажанням.
    static String defaultConfig() {
        String c = "[,\\\\s]+";
        String n = "(-?\\\\d+)";
        String xyz = "(?<x>-?\\\\d+)" + c + "(?<y>-?\\\\d+)" + c + "(?<z>-?\\\\d+)";
        return """
{
  "ttlSeconds": 600,
  "hideDistance": 6,
  "events": [
    { "name": "Містик",   "color": "#B455FF", "regex": "(?i)мистик.*?%s" },
    { "name": "Метеорит", "color": "#FF7A2E", "regex": "(?i)метеорит.*?%s" }
  ]
}
""".formatted(xyz, xyz);
    }
}
