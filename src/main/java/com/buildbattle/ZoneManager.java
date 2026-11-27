package com.buildbattle;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Build zones. Inside a zone a player is in creative mode with a separate "build" inventory.
 * Their survival inventory is saved to disk and given back when they leave (or are teleported out).
 * Saved to <world>/buildbattle_zones.json
 */
public final class ZoneManager {
	public static final String WAND_NAME = "Build Battle Zone Wand";

	public record Zone(int id, String dimKey, String dimId, int x1, int y1, int z1, int x2, int y2, int z2) {}

	private static final class Selection {
		String dimKey;
		String dimId;
		int[] a;
		int[] b;
	}

	private static final List<Zone> ZONES = new ArrayList<>();
	private static final Set<UUID> IN_ZONE = new HashSet<>();
	private static final Set<UUID> WAS_CREATIVE = new HashSet<>();
	private static final Map<UUID, JsonObject> SURVIVAL = new HashMap<>();
	private static final Map<UUID, JsonObject> ZONE_INV = new HashMap<>();
	private static final Map<UUID, Selection> SELECTIONS = new HashMap<>();
	private static int nextId = 1;

	private static MinecraftServer loadedFor;
	private static Path file;

	private ZoneManager() {}

	// ---------------------------------------------------------------- saving

	private static void ensureLoaded(MinecraftServer server) {
		if (loadedFor == server) return;
		loadedFor = server;
		ZONES.clear();
		IN_ZONE.clear();
		WAS_CREATIVE.clear();
		SURVIVAL.clear();
		ZONE_INV.clear();
		nextId = 1;
		file = server.getWorldPath(LevelResource.ROOT).resolve("buildbattle_zones.json");
		if (!Files.exists(file)) return;
		try {
			JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
			for (JsonElement e : root.getAsJsonArray("zones")) {
				JsonObject o = e.getAsJsonObject();
				Zone z = new Zone(o.get("id").getAsInt(), o.get("dimKey").getAsString(), o.get("dimId").getAsString(),
						o.get("x1").getAsInt(), o.get("y1").getAsInt(), o.get("z1").getAsInt(),
						o.get("x2").getAsInt(), o.get("y2").getAsInt(), o.get("z2").getAsInt());
				ZONES.add(z);
				nextId = Math.max(nextId, z.id() + 1);
			}
			for (JsonElement e : root.getAsJsonArray("inZone")) IN_ZONE.add(UUID.fromString(e.getAsString()));
			for (JsonElement e : root.getAsJsonArray("wasCreative")) WAS_CREATIVE.add(UUID.fromString(e.getAsString()));
			for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("survival").entrySet()) {
				SURVIVAL.put(UUID.fromString(e.getKey()), e.getValue().getAsJsonObject());
			}
			for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("zoneInv").entrySet()) {
				ZONE_INV.put(UUID.fromString(e.getKey()), e.getValue().getAsJsonObject());
			}
		} catch (Exception e) {
			BuildBattleMod.LOGGER.error("Could not read {}", file, e);
		}
	}

	private static void save() {
		if (file == null) return;
		JsonObject root = new JsonObject();
		JsonArray zones = new JsonArray();
		for (Zone z : ZONES) {
			JsonObject o = new JsonObject();
			o.addProperty("id", z.id());
			o.addProperty("dimKey", z.dimKey());
			o.addProperty("dimId", z.dimId());
			o.addProperty("x1", z.x1());
			o.addProperty("y1", z.y1());
			o.addProperty("z1", z.z1());
			o.addProperty("x2", z.x2());
			o.addProperty("y2", z.y2());
			o.addProperty("z2", z.z2());
			zones.add(o);
		}
		root.add("zones", zones);
		JsonArray in = new JsonArray();
		for (UUID id : IN_ZONE) in.add(id.toString());
		root.add("inZone", in);
		JsonArray creative = new JsonArray();
		for (UUID id : WAS_CREATIVE) creative.add(id.toString());
		root.add("wasCreative", creative);
		JsonObject survival = new JsonObject();
		for (Map.Entry<UUID, JsonObject> e : SURVIVAL.entrySet()) survival.add(e.getKey().toString(), e.getValue());
		root.add("survival", survival);
		JsonObject zoneInv = new JsonObject();
		for (Map.Entry<UUID, JsonObject> e : ZONE_INV.entrySet()) zoneInv.add(e.getKey().toString(), e.getValue());
		root.add("zoneInv", zoneInv);
		try {
			Files.writeString(file, root.toString());
		} catch (IOException e) {
			BuildBattleMod.LOGGER.error("Could not save {}", file, e);
		}
	}

	// ---------------------------------------------------------------- where are the zones

	private static Zone zoneAt(String dimKey, double x, double y, double z) {
		for (Zone zone : ZONES) {
			if (zone.dimKey().equals(dimKey)
					&& x >= zone.x1() && x < zone.x2() + 1
					&& y >= zone.y1() && y < zone.y2() + 1
					&& z >= zone.z1() && z < zone.z2() + 1) {
				return zone;
			}
		}
		return null;
	}

	private static Zone zoneAtBlock(String dimKey, BlockPos pos) {
		return zoneAt(dimKey, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
	}

	// ---------------------------------------------------------------- the wand

	public static boolean isWand(ItemStack stack) {
		return stack.is(Items.GOLDEN_SHOVEL)
				&& stack.has(DataComponents.CUSTOM_NAME)
				&& stack.getHoverName().getString().equals(WAND_NAME);
	}

	public static boolean giveWand(MinecraftServer server, ServerPlayer player) {
		String name = "custom_name={text:\"" + WAND_NAME + "\",color:\"gold\",bold:true,italic:false}";
		String lore = "lore=[{text:\"Right-click two corners, then /setzone confirm\",color:\"gray\",italic:false}]";
		String glint = "enchantment_glint_override=true";
		String base = "give " + player.getUUID() + " minecraft:golden_shovel[";
		if (BuildBattleMod.ok(server, base + name + "," + lore + "," + glint + "]")) return true;
		if (BuildBattleMod.ok(server, base + name + "," + glint + "]")) return true;
		return BuildBattleMod.ok(server, base + name + "]");
	}

	private static void select(MinecraftServer server, ServerPlayer sp, Level level, BlockPos pos) {
		String dimKey = level.dimension().toString();
		Selection s = SELECTIONS.computeIfAbsent(sp.getUUID(), k -> new Selection());
		int[] at = {pos.getX(), pos.getY(), pos.getZ()};
		String where = at[0] + ", " + at[1] + ", " + at[2];

		boolean startNew = s.a == null || s.b != null || !dimKey.equals(s.dimKey);
		if (startNew) {
			s.dimKey = dimKey;
			s.dimId = BuildBattleMod.dimId(dimKey);
			s.a = at;
			s.b = null;
			BuildBattleMod.ok(server, "title " + sp.getUUID() + " actionbar {text:\"Corner 1 set (" + where
					+ ")\",color:\"green\"}");
		} else {
			s.b = at;
			BuildBattleMod.ok(server, "title " + sp.getUUID() + " actionbar {text:\"Corner 2 set (" + where
					+ ") - now run /setzone confirm\",color:\"green\"}");
		}
	}

	/** Right-click on a block (runs on both hands and both sides). Handles the wand and protects zones. */
	public static InteractionResult useBlock(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
		if (!(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
		MinecraftServer server = BuildBattleMod.serverOf(sp);
		ensureLoaded(server);

		// 1) the zone wand picks corners
		if (isWand(sp.getItemInHand(hand))) {
			if (hand == InteractionHand.MAIN_HAND && BuildBattleMod.isOp(sp)) {
				select(server, sp, level, hit.getBlockPos());
			}
			sp.containerMenu.sendAllDataToRemote();
			return InteractionResult.SUCCESS;
		}

		// 2) zone rules for placing and using blocks
		if (ZONES.isEmpty()) return InteractionResult.PASS;
		String dim = level.dimension().toString();
		BlockPos clicked = hit.getBlockPos();
		BlockPos target = clicked.relative(hit.getDirection());
		boolean clickedIn = zoneAtBlock(dim, clicked) != null;
		boolean targetIn = zoneAtBlock(dim, target) != null;
		boolean flagged = IN_ZONE.contains(sp.getUUID());

		// builders may only touch blocks inside the zone; everyone else may not touch the zone at all
		boolean blocked = flagged ? !(clickedIn && targetIn) : (clickedIn || targetIn);
		if (blocked) {
			sp.containerMenu.sendAllDataToRemote();
			return InteractionResult.FAIL;
		}
		return InteractionResult.PASS;
	}

	public static boolean allowBreak(Level level, Player player, BlockPos pos) {
		if (!(player instanceof ServerPlayer sp)) return true;
		ensureLoaded(BuildBattleMod.serverOf(sp));
		if (ZONES.isEmpty()) return true;
		boolean inside = zoneAtBlock(level.dimension().toString(), pos) != null;
		return IN_ZONE.contains(sp.getUUID()) ? inside : !inside;
	}

	// ---------------------------------------------------------------- creating zones

	private static Zone addZone(String dimKey, String dimId, int ax, int ay, int az, int bx, int by, int bz) {
		Zone zone = new Zone(nextId++, dimKey, dimId,
				Math.min(ax, bx), Math.min(ay, by), Math.min(az, bz),
				Math.max(ax, bx), Math.max(ay, by), Math.max(az, bz));
		ZONES.add(zone);
		save();
		return zone;
	}

	/** Turns the two wand corners into a zone that reaches 80 blocks above the higher corner. */
	public static BuildBattleMod.Result confirm(MinecraftServer server, ServerPlayer sp) {
		ensureLoaded(server);
		Selection s = SELECTIONS.get(sp.getUUID());
		if (s == null || s.a == null || s.b == null) {
			return new BuildBattleMod.Result(false, "Pick two corners first: right-click blocks with the wand.");
		}
		int yMin = Math.min(s.a[1], s.b[1]);
		int yMax = Math.max(s.a[1], s.b[1]) + 80;
		Zone zone = addZone(s.dimKey, s.dimId, s.a[0], yMin, s.a[2], s.b[0], yMax, s.b[2]);
		s.a = null;
		s.b = null;
		return new BuildBattleMod.Result(true, "Zone #" + zone.id() + " created.");
	}

	/** A zone that covers the whole build battle arena. */
	public static BuildBattleMod.Result arenaZone(MinecraftServer server) {
		ensureLoaded(server);
		if (!ArenaManager.exists(server)) {
			return new BuildBattleMod.Result(false, "There is no arena yet. Run /buildbattlearena setup first.");
		}
		int[] b = ArenaManager.bounds();
		Zone zone = addZone(ArenaManager.dimKey(), ArenaManager.dimId(),
				b[0] - b[3] - 1, b[1], b[2] - b[3] - 1, b[0] + b[3] + 1, b[1] + 80, b[2] + b[3] + 1);
		return new BuildBattleMod.Result(true, "Zone #" + zone.id() + " now covers the whole arena.");
	}

	public static List<String> listLines(MinecraftServer server) {
		ensureLoaded(server);
		List<String> out = new ArrayList<>();
		if (ZONES.isEmpty()) {
			out.add("There are no zones yet. Use /setzone to get the wand.");
			return out;
		}
		out.add("--- Zones ---");
		for (Zone z : ZONES) {
			out.add("#" + z.id() + " " + z.dimId() + " from " + z.x1() + ", " + z.y1() + ", " + z.z1()
					+ " to " + z.x2() + ", " + z.y2() + ", " + z.z2());
		}
		return out;
	}

	public static BuildBattleMod.Result remove(MinecraftServer server, int id) {
		ensureLoaded(server);
		boolean removed = ZONES.removeIf(z -> z.id() == id);
		if (!removed) return new BuildBattleMod.Result(false, "No zone with id " + id);
		save();
		return new BuildBattleMod.Result(true, "Zone #" + id + " removed. Players inside get their normal inventory back.");
	}

	// ---------------------------------------------------------------- swapping inventories

	private static JsonObject snapshot(MinecraftServer server, Inventory inv) {
		RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, server.registryAccess());
		JsonObject o = new JsonObject();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack stack = inv.getItem(i);
			if (stack.isEmpty()) continue;
			try {
				o.add(String.valueOf(i), ItemStack.CODEC.encodeStart(ops, stack).getOrThrow());
			} catch (Exception e) {
				BuildBattleMod.LOGGER.warn("Could not save an item: {}", e.toString());
			}
		}
		return o;
	}

	private static void restore(MinecraftServer server, Inventory inv, JsonObject saved) {
		RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, server.registryAccess());
		for (Map.Entry<String, JsonElement> e : saved.entrySet()) {
			try {
				int slot = Integer.parseInt(e.getKey());
				inv.setItem(slot, ItemStack.CODEC.parse(ops, e.getValue()).getOrThrow());
			} catch (Exception ex) {
				BuildBattleMod.LOGGER.warn("Could not restore an item: {}", ex.toString());
			}
		}
	}

	private static void enter(MinecraftServer server, ServerPlayer p) {
		UUID id = p.getUUID();
		Inventory inv = p.getInventory();

		// the survival inventory is written to disk BEFORE anything is cleared
		SURVIVAL.put(id, snapshot(server, inv));
		if (p.isCreative()) {
			WAS_CREATIVE.add(id);
		} else {
			WAS_CREATIVE.remove(id);
		}
		IN_ZONE.add(id);
		save();

		inv.clearContent();
		JsonObject buildInv = ZONE_INV.get(id);
		if (buildInv != null) restore(server, inv, buildInv);

		BuildBattleMod.ok(server, "gamemode creative " + id);
		BuildBattleMod.ok(server, "title " + id
				+ " actionbar {text:\"Build zone: creative mode with your build inventory\",color:\"green\"}");
	}

	private static void leave(MinecraftServer server, ServerPlayer p) {
		UUID id = p.getUUID();
		Inventory inv = p.getInventory();

		ZONE_INV.put(id, snapshot(server, inv)); // keep the build inventory for next time
		inv.clearContent();
		JsonObject survival = SURVIVAL.remove(id);
		if (survival != null) restore(server, inv, survival);
		boolean creative = WAS_CREATIVE.remove(id);
		IN_ZONE.remove(id);
		save();

		BuildBattleMod.ok(server, "gamemode " + (creative ? "creative" : "survival") + " " + id);
		BuildBattleMod.ok(server, "effect give " + id + " minecraft:slow_falling 4 0 true");
		BuildBattleMod.ok(server, "title " + id + " actionbar {text:\"You left the build zone\",color:\"yellow\"}");
	}

	/** Checked every 2 ticks: this is what also catches /tp out of (or into) a zone. */
	public static void tick(MinecraftServer server) {
		if (BuildBattleMod.ticks % 2 != 0) return;
		ensureLoaded(server);
		if (ZONES.isEmpty() && IN_ZONE.isEmpty()) return;

		for (ServerPlayer p : new ArrayList<>(server.getPlayerList().getPlayers())) {
			if (p.isSpectator() || !p.isAlive()) continue;
			UUID id = p.getUUID();
			boolean inside = zoneAt(p.level().dimension().toString(), p.getX(), p.getY(), p.getZ()) != null;
			boolean flagged = IN_ZONE.contains(id);
			if (inside && !flagged) {
				enter(server, p);
			} else if (!inside && flagged) {
				leave(server, p);
			}
		}

		// nothing may be dropped inside a zone
		for (Zone z : ZONES) {
			BuildBattleMod.ok(server, "execute in " + z.dimId() + " run kill @e[type=minecraft:item,x=" + z.x1()
					+ ",y=" + z.y1() + ",z=" + z.z1() + ",dx=" + (z.x2() - z.x1() + 1) + ",dy=" + (z.y2() - z.y1() + 1)
					+ ",dz=" + (z.z2() - z.z1() + 1) + "]");
		}
	}
}
