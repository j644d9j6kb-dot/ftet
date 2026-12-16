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

    static final int BG = 0xB0101014, BORDER = 0x40FFFFFF, TXT = 0xFFFFFFFF, DIM = 0xFF9A9AA6;

    static void panel(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2) {
        g.fill(x1 + 1, y1, x2 - 1, y2, BG);
        g.fill(x1, y1 + 1, x2, y2 - 1, BG);
        g.fill(x1 + 1, y1, x2 - 1, y1 + 1, BORDER);
        g.fill(x1 + 1, y2 - 1, x2 - 1, y2, BORDER);
        g.fill(x1, y1 + 1, x1 + 1, y2 - 1, BORDER);
        g.fill(x2 - 1, y1 + 1, x2, y2 - 1, BORDER);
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
        List<Mark> alive = new ArrayList<>();
        Map<Mark, Double> dists = new HashMap<>();

        for (Mark mk : MARKS) {
            if (now > mk.expires) { MARKS.remove(mk); continue; }
            Vec3 d = new Vec3(mk.x + 0.5, mk.y, mk.z + 0.5).subtract(eye);
            double dist = d.length();
            if (dist < hideDistance) { MARKS.remove(mk); continue; }
            alive.add(mk);
            dists.put(mk, dist);

            double cx = d.dot(r), cy = d.dot(u), cz = d.dot(f);
            double sx, sy;
            if (cz > 0.01) {
                sx = w / 2.0 + cx / cz * scale;
                sy = h / 2.0 - cy / cz * scale;
            } else {
                sx = w / 2.0 + (cx >= 0 ? 1 : -1) * w;
                sy = h / 2.0 - cy * 50;
            }

            String label = mk.name + "  " + (int) dist + "м";
            int tw = mc.font.width(label);
            int bw = tw + 16, bh = 15;
            int bx = (int) Math.max(2, Math.min(w - bw - 2, sx - bw / 2.0));
            int by = (int) Math.max(2, Math.min(h - bh - 2, sy - bh / 2.0));

            panel(g, bx, by, bx + bw, by + bh);
            g.fill(bx + 5, by + 5, bx + 9, by + 9, mk.color);
            g.text(mc.font, label, bx + 12, by + 3, TXT, false);
            double left = Math.max(0, Math.min(1, (mk.expires - now) / (double) ttlMs));
            g.fill(bx + 2, by + bh - 2, bx + 2 + (int) ((bw - 4) * left), by + bh - 1, mk.color);
        }

        if (alive.isEmpty()) return;
        alive.sort(Comparator.comparingDouble(dists::get));
        int px = 6, py = 36, pw = 118;
        int ph = 16 + alive.size() * 11 + 2;
        panel(g, px, py, px + pw, py + ph);
        g.text(mc.font, "Events", px + 6, py + 4, TXT, false);
        g.fill(px + 3, py + 14, px + pw - 3, py + 15, BORDER);
        int ry = py + 18;
        for (Mark mk : alive) {
            String dist = (int) (double) dists.get(mk) + "м";
            g.fill(px + 6, ry + 2, px + 9, ry + 5, mk.color);
            g.text(mc.font, mk.name, px + 13, ry, TXT, false);
            g.text(mc.font, dist, px + pw - 6 - mc.font.width(dist), ry, DIM, false);
            ry += 11;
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
