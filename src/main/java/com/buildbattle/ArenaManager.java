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
 * plot boundaries, grass inside, and a round pad with the pipe at the top of the middle.
 * Saved to <world>/buildbattle_arena.json
 */
public final class ArenaManager {
	public static final List<String> COLORS = List.of(
			"white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
			"light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

	/** Colors the topic text can have. */
	public static final List<String> TEXT_COLORS = List.of(
			"red", "dark_red", "gold", "yellow", "green", "dark_green", "aqua", "dark_aqua",
			"blue", "dark_blue", "light_purple", "dark_purple", "white", "gray", "dark_gray", "black");

	/** The arena sizes you can pick in /buildbattlearena setup. */
	public static final List<String> SIZES = List.of("small", "medium", "large", "extra_large", "gigantic");

	/** How tall the walls are (blocks above the ground). */
	private static final int HEIGHT = 70;

	/** How many rows of the floor plan are built per server tick. */
	private static final int ROWS_PER_TICK = 20;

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

	/** An arena that is being built (big arenas are built a few rows per tick, after their ground has loaded). */
	private static final class Job {
		final UUID owner;
		final String dimKey;
		final String dimId;
		final int x0;
		final int z0;
		final int ground;
		final int top;
		final int r;
		final int reach;
		final int n;
		final double sector;
		final List<String> colors;
		final List<int[]> tiles;
		final long startedAt;
		int phase = 0; // 0 = waiting for the ground to load, 1 = building
		int nextRow;

		Job(UUID owner, String dimKey, String dimId, int x0, int z0, int ground, int top, int r, int n,
			List<String> colors, List<int[]> tiles) {
			this.owner = owner;
			this.dimKey = dimKey;
			this.dimId = dimId;
			this.x0 = x0;
			this.z0 = z0;
			this.ground = ground;
			this.top = top;
			this.r = r;
			this.reach = r + 2;
			this.n = n;
			this.sector = 2 * Math.PI / n;
			this.colors = new ArrayList<>(colors);
			this.tiles = tiles;
			this.startedAt = BuildBattleMod.ticks;
			this.nextRow = -this.reach;
		}
	}

	private static Job job;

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
		job = null;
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

	// ---------------------------------------------------------------- world settings

	private static void firstOk(MinecraftServer server, String... commands) {
		for (String command : commands) {
			if (BuildBattleMod.ok(server, command)) return;
		}
	}

	/** No natural mob spawning, every mob killed, and keep inventory on. */
	private static void prepareWorld(MinecraftServer server) {
		// the game renamed these rules, so try the new names and then the old ones
		firstOk(server, "gamerule keep_inventory true", "gamerule minecraft:keep_inventory true",
				"gamerule keepInventory true");
		firstOk(server, "gamerule spawn_mobs false", "gamerule minecraft:spawn_mobs false",
				"gamerule doMobSpawning false");
		BuildBattleMod.ok(server, "gamerule spawn_monsters false");

		// every mob goes (displays, armor stands, frames and paintings stay, so the topic text is not affected)
		BuildBattleMod.ok(server, "kill @e[type=!minecraft:player,type=!minecraft:item_display,"
				+ "type=!minecraft:text_display,type=!minecraft:block_display,type=!minecraft:interaction,"
				+ "type=!minecraft:marker,type=!minecraft:armor_stand,type=!minecraft:item_frame,"
				+ "type=!minecraft:glow_item_frame,type=!minecraft:painting]");
	}

	// ---------------------------------------------------------------- /buildbattlearena setup

	private static int sizeFactor(String size) {
		return switch (size) {
			case "small" -> 29;
			case "medium" -> 45;
			case "large" -> 65;
			case "extra_large" -> 90;
			default -> 125;
		};
	}

	/**
	 * What belongs at one spot of the floor plan, as seen from above:
	 * "B" = the bedrock ring on the ground, "W:color" = a tall wall along a plot boundary,
	 * "G" = the grass floor of the plots, null = outside the arena.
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
		return "G";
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
			block = "minecraft:grass_block";
		}
		BuildBattleMod.ok(server, in + "fill " + xa + " " + ground + " " + z + " " + xb + " " + topY + " " + z + " " + block);
	}

	private static void buildRow(MinecraftServer server, Job j, int dz) {
		String in = "execute in " + j.dimId + " run ";
		String current = null;
		int start = 0;
		for (int dx = -j.reach; dx <= j.reach + 1; dx++) {
			String cell = dx <= j.reach ? cellAt(dx, dz, j.r, j.n, j.sector, j.colors) : null;
			if (!Objects.equals(cell, current)) {
				if (current != null) {
					buildRun(server, in, j.x0 + start, j.x0 + dx - 1, j.z0 + dz, j.ground, j.top, current);
				}
				current = cell;
				start = dx;
			}
		}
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

	/** Starts building the arena. Big ones take a moment: first the ground loads, then it is built row by row. */
	public static BuildBattleMod.Result setup(MinecraftServer server, ServerPlayer player, String size,
											  List<String> colors) {
		ensureLoaded(server);
		if (job != null) {
			return new BuildBattleMod.Result(false, "An arena is already being built. Wait until it is done.");
		}
		int n = colors.size();
		if (n < 2 || n > 8) return new BuildBattleMod.Result(false, "Use between 2 and 8 colors.");

		int r = (int) Math.round(sizeFactor(size) * Math.sqrt(n));
		BlockPos p = player.blockPosition();
		int x0 = p.getX();
		int z0 = p.getZ();
		int ground = p.getY() - 1;                 // the ground you are standing on
		int top = Math.min(300, ground + HEIGHT);  // the top of the walls
		String key = player.level().dimension().toString();
		String id = BuildBattleMod.dimId(key);
		int reach = r + 2;

		prepareWorld(server);
		BuildBattleMod.ok(server, "kill @e[tag=buildbattle_pipe]");

		// load every chunk the arena covers (one command holds at most 256 chunks, so it goes in tiles)
		List<int[]> tiles = new ArrayList<>();
		for (int tx = x0 - reach; tx <= x0 + reach; tx += 192) {
			for (int tz = z0 - reach; tz <= z0 + reach; tz += 192) {
				int[] tile = {tx, tz, Math.min(tx + 191, x0 + reach), Math.min(tz + 191, z0 + reach)};
				tiles.add(tile);
				BuildBattleMod.ok(server, "execute in " + id + " run forceload add "
						+ tile[0] + " " + tile[1] + " " + tile[2] + " " + tile[3]);
			}
		}

		job = new Job(player.getUUID(), key, id, x0, z0, ground, top, r, n, colors, tiles);
		return new BuildBattleMod.Result(true, "Building a " + size.replace('_', ' ') + " arena: " + n + " plots, "
				+ (2 * r + 1) + " blocks across. This takes a moment, and I'll tell you when it is ready.");
	}

	private static boolean allLoaded(MinecraftServer server, Job j) {
		for (int[] t : j.tiles) {
			int[] xs = {t[0], t[2]};
			int[] zs = {t[1], t[3]};
			for (int x : xs) {
				for (int z : zs) {
					if (!BuildBattleMod.ok(server, "execute in " + j.dimId + " if loaded " + x + " " + j.ground + " " + z)) {
						return false;
					}
				}
			}
		}
		return true;
	}

	/** Called every server tick: moves the arena that is being built along. */
	public static void tick(MinecraftServer server) {
		Job j = job;
		if (j == null) return;

		if (j.phase == 0) {
			if (BuildBattleMod.ticks % 10 != 0) return;
			// go ahead when the ground is loaded, or after a minute at the latest
			if (allLoaded(server, j) || BuildBattleMod.ticks - j.startedAt > 1200) j.phase = 1;
			return;
		}

		int rows = 0;
		while (j.nextRow <= j.reach && rows < ROWS_PER_TICK) {
			buildRow(server, j, j.nextRow);
			j.nextRow++;
			rows++;
		}
		if (j.nextRow > j.reach) finish(server, j);
	}

	private static void finish(MinecraftServer server, Job j) {
		String in = "execute in " + j.dimId + " run ";
		buildCenter(server, in, j.x0, j.z0, j.ground, j.top, j.n, j.sector, j.colors);

		exists = true;
		dimKey = j.dimKey;
		dimId = j.dimId;
		cx = j.x0;
		floorY = j.ground;
		cz = j.z0;
		radius = j.r;
		PLOT_COLORS.clear();
		PLOT_COLORS.addAll(j.colors);
		ASSIGN.clear();
		save();

		// onto the ground of the first plot
		ServerPlayer owner = server.getPlayerList().getPlayer(j.owner);
		if (owner != null) {
			double a = 0.5 * j.sector;
			BuildBattleMod.ok(server, in + "tp " + j.owner + " "
					+ BuildBattleMod.num(j.x0 + 0.5 + 10 * Math.cos(a)) + " " + (j.ground + 1) + " "
					+ BuildBattleMod.num(j.z0 + 0.5 + 10 * Math.sin(a)));
			BuildBattleMod.ok(server, "tellraw " + j.owner + " {text:\"The arena is ready! Next: /buildbattlearena assign\","
					+ "color:\"green\",bold:true}");
		}

		// the ground does not need to stay loaded any more
		for (int[] t : j.tiles) {
			BuildBattleMod.ok(server, in + "forceload remove " + t[0] + " " + t[1] + " " + t[2] + " " + t[3]);
		}

		prepareWorld(server); // anything that spawned while it was being built
		job = null;
	}

	// ---------------------------------------------------------------- /buildbattlearena assign

	public static BuildBattleMod.Result assign(MinecraftServer server) {
		ensureLoaded(server);
		if (!exists) {
			return new BuildBattleMod.Result(false,
					"There is no arena yet. Stand on flat ground and run /buildbattlearena setup <size> <colors>.");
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

			// next to the wall that has this plot's color (the wall at the start of the plot)
			double a = i * sector + Math.min(sector * 0.4, 6.0 / (0.6 * radius));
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
