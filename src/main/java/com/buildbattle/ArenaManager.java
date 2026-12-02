package com.buildbattle;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The arena, built like the Build Battle Template: a bedrock ring on the ground, tall colored walls along the
 * plot boundaries, and a round pad with the pipe at the top of the middle. Saved to <world>/buildbattle_arena.json
 */
public final class ArenaManager {
	public static final List<String> COLORS = List.of(
			"white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
			"light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

	/** Colors the topic text can have. */
	public static final List<String> TEXT_COLORS = List.of(
			"red", "dark_red", "gold", "yellow", "green", "dark_green", "aqua", "dark_aqua",
			"blue", "dark_blue", "light_purple", "dark_purple", "white", "gray", "dark_gray", "black");

	/** How tall the walls are (blocks above the ground). */
	private static final int HEIGHT = 70;

	private static final Map<String, String> HEX = Map.ofEntries(
			Map.entry("white", "#FFFFFF"), Map.entry("orange", "#F9801D"), Map.entry("magenta", "#C74EBD"),
			Map.entry("light_blue", "#3AB3DA"), Map.entry("yellow", "#FED83D"), Map.entry("lime", "#80C71F"),
			Map.entry("pink", "#F38BAA"), Map.entry("gray", "#8B9396"), Map.entry("light_gray", "#9D9D97"),
			Map.entry("cyan", "#169C9C"), Map.entry("purple", "#8932B8"), Map.entry("blue", "#5A6BFF"),
			Map.entry("brown", "#A8683A"), Map.entry("green", "#5E7C16"), Map.entry("red", "#B02E26"),
			Map.entry("black", "#AAAAAA"));

	private static boolean exists;
	private static String dimKey = "";
	private static String dimId = "minecraft:overworld";
	private static int cx;
	private static int floorY; // the ground level of the arena (players stand on top of this)
	private static int cz;
	private static int radius;
	private static String topic = "";
	private static String topicColor = "red";
	private static final List<String> PLOT_COLORS = new ArrayList<>();
	private static final Map<UUID, Integer> ASSIGN = new HashMap<>();
	private static long topicCounter;

	private static MinecraftServer loadedFor;
	private static Path file;

	private ArenaManager() {}

	// ---------------------------------------------------------------- saving

	private static void ensureLoaded(MinecraftServer server) {
		if (loadedFor == server) return;
		loadedFor = server;
		exists = false;
		PLOT_COLORS.clear();
		ASSIGN.clear();
		topic = "";
		topicColor = "red";
		file = server.getWorldPath(LevelResource.ROOT).resolve("buildbattle_arena.json");
		if (!Files.exists(file)) return;
		try {
			JsonObject o = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
			exists = o.get("exists").getAsBoolean();
			dimKey = o.get("dimKey").getAsString();
			dimId = o.get("dimId").getAsString();
			cx = o.get("cx").getAsInt();
			floorY = o.get("floorY").getAsInt();
			cz = o.get("cz").getAsInt();
			radius = o.get("radius").getAsInt();
			topic = o.get("topic").getAsString();
			if (o.has("topicColor")) topicColor = o.get("topicColor").getAsString();
			for (JsonElement e : o.getAsJsonArray("colors")) PLOT_COLORS.add(e.getAsString());
			for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("assign").entrySet()) {
				ASSIGN.put(UUID.fromString(e.getKey()), e.getValue().getAsInt());
			}
		} catch (Exception e) {
			BuildBattleMod.LOGGER.error("Could not read {}", file, e);
		}
	}

	private static void save() {
		if (file == null) return;
		JsonObject o = new JsonObject();
		o.addProperty("exists", exists);
		o.addProperty("dimKey", dimKey);
		o.addProperty("dimId", dimId);
		o.addProperty("cx", cx);
		o.addProperty("floorY", floorY);
		o.addProperty("cz", cz);
		o.addProperty("radius", radius);
		o.addProperty("topic", topic);
		o.addProperty("topicColor", topicColor);
		JsonArray colors = new JsonArray();
		for (String c : PLOT_COLORS) colors.add(c);
		o.add("colors", colors);
		JsonObject assign = new JsonObject();
		for (Map.Entry<UUID, Integer> e : ASSIGN.entrySet()) {
			assign.addProperty(e.getKey().toString(), e.getValue());
		}
		o.add("assign", assign);
		try {
			Files.writeString(file, o.toString());
		} catch (IOException e) {
			BuildBattleMod.LOGGER.error("Could not save {}", file, e);
		}
	}

	// ---------------------------------------------------------------- reading the arena

	public static boolean exists(MinecraftServer server) {
		ensureLoaded(server);
		return exists;
	}

	/** {centerX, groundY, centerZ, radius} */
	public static int[] bounds() {
		return new int[] {cx, floorY, cz, radius};
	}

	public static String dimKey() {
		return dimKey;
	}

	public static String dimId() {
		return dimId;
	}

	public static String topic() {
		return topic;
	}

	public static String topicColor() {
		return topicColor;
	}

	public static String plotHex(UUID id) {
		Integer index = ASSIGN.get(id);
		if (index == null || index >= PLOT_COLORS.size()) return "#FFFFFF";
		return HEX.get(PLOT_COLORS.get(index));
	}

	public static boolean isPipe(MinecraftServer server, String key, BlockPos pos) {
		ensureLoaded(server);
		return exists && key.equals(dimKey) && pos.getX() == cx && pos.getY() == floorY + HEIGHT + 3 && pos.getZ() == cz;
	}

	// ---------------------------------------------------------------- /buildbattlearena setup

	/**
	 * What belongs at one spot of the floor plan, as seen from above:
	 * "B" = the bedrock ring on the ground, "W:color" = a tall wall along a plot boundary,
	 * "F:color" = the colored ground of a plot, null = outside the arena.
	 */
	private static String cellAt(int dx, int dz, int r, int n, double sector, List<String> colors) {
		double d = Math.sqrt((double) dx * dx + (double) dz * dz);
		if (d > r + 1.5) return null;            // outside the ring
		if (d > r - 0.5) return "B";            // the ring: two blocks wide, just outside the walls

		// the walls: one block thick, from the middle out to the ring, one for each plot
		if (d >= 1.5) {
			for (int k = 0; k < n; k++) {
				double a = k * sector;
				double along = dx * Math.cos(a) + dz * Math.sin(a);
				double across = Math.abs(-dx * Math.sin(a) + dz * Math.cos(a));
				if (along > 0 && across < 0.6) return "W:" + colors.get(k);
			}
		}

		double angle = Math.atan2(dz, dx);
		if (angle < 0) angle += 2 * Math.PI;
		int index = Math.min(n - 1, (int) (angle / sector));
		return "F:" + colors.get(index);
	}

	/** Builds one straight stretch (along x) of the floor plan. */
	private static void buildRun(MinecraftServer server, String in, int xa, int xb, int z, int ground, int top, String cell) {
		String block;
		int topY = ground;
		if (cell.equals("B")) {
			block = "minecraft:bedrock";
		} else if (cell.startsWith("W:")) {
			block = "minecraft:" + cell.substring(2) + "_concrete";
			topY = top; // the wall goes all the way up
		} else {
			block = "minecraft:" + cell.substring(2) + "_concrete";
		}
		BuildBattleMod.ok(server, in + "fill " + xa + " " + ground + " " + z + " " + xb + " " + topY + " " + z + " " + block);
	}

	/** One block of the round pad: bedrock edge, bedrock center, plot colors in between. */
	private static String padBlock(int dx, int dz, int n, double sector, List<String> colors) {
		double d = Math.sqrt((double) dx * dx + (double) dz * dz);
		if (d > 4.5) return null;
		if (d > 3.8 || (dx == 0 && dz == 0)) return "minecraft:bedrock";

		double angle = Math.atan2(dz, dx);
		if (angle < 0) angle += 2 * Math.PI;
		int index = Math.min(n - 1, (int) (angle / sector));
		return "minecraft:" + colors.get(index) + "_concrete";
	}

	/** A bedrock pillar up from the ground, a small colored pad two blocks above the walls, and the pipe on top. */
	private static void buildCenter(MinecraftServer server, String in, int x0, int z0, int ground, int top,
									int n, double sector, List<String> colors) {
		int padY = top + 2;

		BuildBattleMod.ok(server, in + "fill " + x0 + " " + ground + " " + z0 + " " + x0 + " " + padY + " " + z0
				+ " minecraft:bedrock");

		for (int dz = -4; dz <= 4; dz++) {
			String current = null;
			int start = 0;
			for (int dx = -5; dx <= 5; dx++) {
				String block = padBlock(dx, dz, n, sector, colors);
				if (!Objects.equals(block, current)) {
					if (current != null) {
						BuildBattleMod.ok(server, in + "fill " + (x0 + start) + " " + padY + " " + (z0 + dz) + " "
								+ (x0 + dx - 1) + " " + padY + " " + (z0 + dz) + " " + current);
					}
					current = block;
					start = dx;
				}
			}
		}

		BuildBattleMod.ok(server, in + "fill " + x0 + " " + (padY + 1) + " " + z0 + " "
				+ x0 + " " + (padY + 7) + " " + z0 + " minecraft:air");
		BuildBattleMod.ok(server, in + "setblock " + x0 + " " + (padY + 1) + " " + z0
				+ " buildbattle:build_battle_pipe");
	}

	public static BuildBattleMod.Result setup(MinecraftServer server, ServerPlayer player, List<String> colors) {
		ensureLoaded(server);
		int n = colors.size();
		if (n < 2 || n > 8) return new BuildBattleMod.Result(false, "Use between 2 and 8 colors.");

		int r = (int) Math.round(29 * Math.sqrt(n)); // 3 plots: 50 blocks from the middle, like the template
		BlockPos p = player.blockPosition();
		int x0 = p.getX();
		int z0 = p.getZ();
		int ground = p.getY() - 1;                 // the ground you are standing on
		int top = Math.min(300, ground + HEIGHT);  // the top of the walls
		String key = player.level().dimension().toString();
		String id = BuildBattleMod.dimId(key);
		String in = "execute in " + id + " run ";
		double sector = 2 * Math.PI / n;

		BuildBattleMod.ok(server, "kill @e[tag=buildbattle_pipe]");

		// the floor plan, one row at a time, joining neighbouring spots of the same kind into one fill
		int reach = r + 2;
		for (int dz = -reach; dz <= reach; dz++) {
			String current = null;
			int start = 0;
			for (int dx = -reach; dx <= reach + 1; dx++) {
				String cell = dx <= reach ? cellAt(dx, dz, r, n, sector, colors) : null;
				if (!Objects.equals(cell, current)) {
					if (current != null) {
						buildRun(server, in, x0 + start, x0 + dx - 1, z0 + dz, ground, top, current);
					}
					current = cell;
					start = dx;
				}
			}
		}

		buildCenter(server, in, x0, z0, ground, top, n, sector, colors);

		// onto the ground of the first plot
		double a = 0.5 * sector;
		BuildBattleMod.ok(server, in + "tp " + player.getUUID() + " "
				+ BuildBattleMod.num(x0 + 0.5 + 10 * Math.cos(a)) + " " + (ground + 1) + " "
				+ BuildBattleMod.num(z0 + 0.5 + 10 * Math.sin(a)));

		exists = true;
		dimKey = key;
		dimId = id;
		cx = x0;
		floorY = ground;
		cz = z0;
		radius = r;
		PLOT_COLORS.clear();
		PLOT_COLORS.addAll(colors);
		ASSIGN.clear();
		save();

		return new BuildBattleMod.Result(true, "Arena built: " + n + " plots, " + (2 * r + 1)
				+ " blocks across, walls " + (top - ground) + " high. Next: /buildbattlearena assign");
	}

	// ---------------------------------------------------------------- /buildbattlearena assign

	public static BuildBattleMod.Result assign(MinecraftServer server) {
		ensureLoaded(server);
		if (!exists) {
			return new BuildBattleMod.Result(false,
					"There is no arena yet. Stand on flat ground and run /buildbattlearena setup <colors>.");
		}

		List<ServerPlayer> players = new ArrayList<>();
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (!BuildBattleMod.isOp(p)) players.add(p);
		}
		if (players.isEmpty()) {
			return new BuildBattleMod.Result(false, "There are no non-op players online to assign.");
		}

		int n = PLOT_COLORS.size();
		double sector = 2 * Math.PI / n;
		String in = "execute in " + dimId + " run ";
		ASSIGN.clear();

		for (int i = 0; i < players.size() && i < n; i++) {
			ServerPlayer p = players.get(i);
			ASSIGN.put(p.getUUID(), i);

			double a = (i + 0.5) * sector;
			double x = cx + 0.5 + 0.6 * radius * Math.cos(a);
			double z = cz + 0.5 + 0.6 * radius * Math.sin(a);
			BuildBattleMod.ok(server, in + "tp " + p.getUUID() + " " + BuildBattleMod.num(x) + " " + (floorY + 1)
					+ " " + BuildBattleMod.num(z) + " facing " + BuildBattleMod.num(cx + 0.5) + " " + (floorY + 2)
					+ " " + BuildBattleMod.num(cz + 0.5));

			String hex = HEX.get(PLOT_COLORS.get(i));
			String colorName = PLOT_COLORS.get(i).replace('_', ' ');
			BuildBattleMod.ok(server, "title " + p.getUUID() + " times 10 60 20");
			BuildBattleMod.ok(server, "title " + p.getUUID() + " subtitle {text:\"You are " + colorName
					+ "\",color:\"" + hex + "\"}");
			BuildBattleMod.ok(server, "title " + p.getUUID() + " title {text:\"Build Battle!\",color:\"gold\",bold:true}");
		}
		save();

		String message = "Assigned " + Math.min(players.size(), n) + " players to plots.";
		if (players.size() > n) {
			message += " " + (players.size() - n) + " players have no plot (there are only " + n + " plots).";
		}
		return new BuildBattleMod.Result(true, message);
	}

	// ---------------------------------------------------------------- the topic

	public static BuildBattleMod.Result setTopic(MinecraftServer server, String text) {
		ensureLoaded(server);
		String cleaned = text.trim();
		if (cleaned.length() > 80) cleaned = cleaned.substring(0, 80);
		topic = cleaned;
		save();
		return new BuildBattleMod.Result(true, "Topic set to: " + topic);
	}

	public static BuildBattleMod.Result setTopicColor(MinecraftServer server, String color) {
		ensureLoaded(server);
		if (!TEXT_COLORS.contains(color)) {
			return new BuildBattleMod.Result(false, "Unknown color. Options: " + String.join(", ", TEXT_COLORS));
		}
		topicColor = color;
		save();
		return new BuildBattleMod.Result(true, "Topic text color is now " + color.replace('_', ' ') + ".");
	}

	private static String transformation(double rise, double scale) {
		String s = String.format(java.util.Locale.ROOT, "%.3f", scale) + "f";
		return "transformation:{left_translation:[0f," + String.format(java.util.Locale.ROOT, "%.3f", rise)
				+ "f,0f],right_translation:[0f,0f,0f],left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],"
				+ "scale:[" + s + "," + s + "," + s + "]}";
	}

	/** Older entry point (the pipe does this itself now). */
	public static void showTopic(MinecraftServer server) {
		ensureLoaded(server);
		if (!exists) return;
		String text = topic.isEmpty() ? "No topic yet!" : topic;
		String tag = "bbtopic" + (++topicCounter);
		String in = "execute in " + dimId + " run ";
		String at = BuildBattleMod.num(cx + 0.5) + " " + BuildBattleMod.num(floorY + HEIGHT + 4.5) + " "
				+ BuildBattleMod.num(cz + 0.5);

		BuildBattleMod.ok(server, in + "summon minecraft:text_display " + at + " {Tags:[\"buildbattle_topic\",\""
				+ tag + "\"],billboard:\"center\",interpolation_duration:80," + transformation(0, 3)
				+ ",text:[{text:\"BUILD TOPIC\\n\",color:\"gray\"},{text:\"" + BuildBattleMod.esc(text)
				+ "\",color:\"" + topicColor + "\",bold:true}]}");
		BuildBattleMod.schedule(2, "data merge entity @e[tag=" + tag + ",limit=1] {start_interpolation:0,"
				+ "interpolation_duration:80," + transformation(14, 3) + "}");
		BuildBattleMod.schedule(110, "kill @e[tag=" + tag + "]");
	}

	private static String pretty(String color) {
		StringBuilder sb = new StringBuilder();
		for (String word : color.split("_")) {
			if (sb.length() > 0) sb.append(' ');
			sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
		}
		return sb.toString();
	}

	/** Shift + right-click on the pipe (ops): a screen with a text box for the topic and a color picker. */
	public static void openTopicDialog(MinecraftServer server, ServerPlayer player) {
		ensureLoaded(server);

		StringBuilder options = new StringBuilder("[");
		for (int i = 0; i < TEXT_COLORS.size(); i++) {
			String c = TEXT_COLORS.get(i);
			if (i > 0) options.append(",");
			options.append("{id:\"").append(c).append("\",display:{text:\"").append(pretty(c))
					.append("\",color:\"").append(c).append("\"}");
			if (c.equals(topicColor)) options.append(",initial:true");
			options.append("}");
		}
		options.append("]");

		BuildBattleMod.ok(server, "dialog show " + player.getUUID()
				+ " {type:\"minecraft:confirmation\",title:{text:\"Set the build topic\",color:\"gold\"},"
				+ "can_close_with_escape:true,"
				+ "inputs:[{type:\"minecraft:text\",key:\"topic\",label:\"Topic\",width:300,max_length:80,initial:\""
				+ BuildBattleMod.esc(topic) + "\"},"
				+ "{type:\"minecraft:single_option\",key:\"color\",label:\"Text color\",width:200,options:" + options + "}],"
				+ "yes:{label:{text:\"Set topic\",color:\"green\"},action:{type:\"minecraft:dynamic/run_command\","
				+ "template:\"buildbattlearena settopic $(color) $(topic)\"}},"
				+ "no:{label:{text:\"Cancel\",color:\"red\"}}}");
	}
}
