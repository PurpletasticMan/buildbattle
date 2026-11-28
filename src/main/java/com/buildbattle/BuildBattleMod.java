package com.buildbattle;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class BuildBattleMod implements ModInitializer {
	public static final String MOD_ID = "buildbattle";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	/** The outcome of an action, with a message to show the op. */
	public record Result(boolean ok, String message) {}

	private record Task(long at, String command) {}

	private static CommandDispatcher<CommandSourceStack> dispatcher;
	public static long ticks;
	private static final List<Task> TASKS = new ArrayList<>();
	private static final Map<UUID, Long> LAST_CLICK = new HashMap<>();

	@Override
	public void onInitialize() {
		CommandRegistrationCallback.EVENT.register((d, buildContext, environment) -> register(d));
		ServerTickEvents.END_SERVER_TICK.register(BuildBattleMod::tick);
		UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) ->
				useEntity(player, level, hand, entity));
		PipeBlocks.register();
		UseBlockCallback.EVENT.register(PipeBlocks::useBlock);
		UseBlockCallback.EVENT.register(ZoneManager::useBlock);
		PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) ->
				ZoneManager.allowBreak(level, player, pos));
		LOGGER.info("Build Battle loaded");
	}

	// ---------------------------------------------------------------- helpers

	/** Runs a vanilla command as the server. Returns false if it failed. */
	public static boolean ok(MinecraftServer server, String command) {
		try {
			dispatcher.execute(command, server.createCommandSourceStack().withSuppressedOutput());
			return true;
		} catch (CommandSyntaxException e) {
			LOGGER.debug("Command failed: {} ({})", command, e.getMessage());
			return false;
		}
	}

	/** Runs a command later (delay in ticks, 20 ticks = 1 second). */
	public static void schedule(long delayTicks, String command) {
		TASKS.add(new Task(ticks + delayTicks, command));
	}

	public static String esc(String s) {
		return s.replace("\\", "\\\\").replace("\"", "\\\"");
	}

	public static String num(double v) {
		return String.format(Locale.ROOT, "%.2f", v);
	}

	/** Turns "ResourceKey[minecraft:dimension / minecraft:overworld]" into "minecraft:overworld". */
	public static String dimId(String key) {
		int slash = key.indexOf("/ ");
		return slash >= 0 ? key.substring(slash + 2).replace("]", "").trim() : key;
	}

	public static MinecraftServer serverOf(ServerPlayer p) {
		return p.createCommandSourceStack().getServer();
	}

	public static boolean isOp(ServerPlayer p) {
		return Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(p.createCommandSourceStack());
	}

	private static void tick(MinecraftServer server) {
		ticks++;
		if (!TASKS.isEmpty()) {
			List<Task> due = new ArrayList<>();
			for (Task t : TASKS) {
				if (t.at() <= ticks) due.add(t);
			}
			TASKS.removeAll(due);
			for (Task t : due) ok(server, t.command());
		}
		ZoneManager.tick(server);
	}

	// ---------------------------------------------------------------- the pipe (right-click)

	private static InteractionResult useEntity(Player player, Level level, InteractionHand hand, Entity entity) {
		if (!(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
		if (!BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString().equals("minecraft:interaction")) {
			return InteractionResult.PASS;
		}
		MinecraftServer server = serverOf(sp);
		if (!ArenaManager.isPipe(server, level.dimension().toString(), entity.blockPosition())) {
			return InteractionResult.PASS;
		}
		if (hand != InteractionHand.MAIN_HAND) return InteractionResult.SUCCESS;

		// the game sends two packets for one click
		long last = LAST_CLICK.getOrDefault(sp.getUUID(), -100L);
		if (ticks - last < 4) return InteractionResult.SUCCESS;
		LAST_CLICK.put(sp.getUUID(), ticks);

		if (sp.isShiftKeyDown() && isOp(sp)) {
			ArenaManager.openTopicDialog(server, sp);
		} else {
			ArenaManager.showTopic(server);
		}
		return InteractionResult.SUCCESS;
	}

	// ---------------------------------------------------------------- commands

	private static void register(CommandDispatcher<CommandSourceStack> d) {
		dispatcher = d;

		// /buildbattlearena setup <color1> <color2> [... <color8>]
		// /buildbattlearena assign
		// /buildbattlearena topic <text>
		d.register(Commands.literal("buildbattlearena")
				.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				.then(Commands.literal("setup").then(colorChain(1)))
				.then(Commands.literal("assign").executes(BuildBattleMod::assign))
				.then(Commands.literal("topic")
						.then(Commands.argument("text", StringArgumentType.greedyString())
								.executes(BuildBattleMod::topic))));

		// /setzone, /setzone confirm | arena | list | remove <id>
		d.register(Commands.literal("setzone")
				.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				.executes(BuildBattleMod::giveWand)
				.then(Commands.literal("confirm").executes(BuildBattleMod::zoneConfirm))
				.then(Commands.literal("arena").executes(BuildBattleMod::zoneArena))
				.then(Commands.literal("list").executes(BuildBattleMod::zoneList))
				.then(Commands.literal("remove")
						.then(Commands.argument("id", IntegerArgumentType.integer(1))
								.executes(BuildBattleMod::zoneRemove))));

		// /vote <player> (ops), /vote leaderboard, /vote final_leaderboard, /vote cast <1-5> (used by the vote screen)
		d.register(Commands.literal("vote")
				.then(Commands.literal("cast")
						.then(Commands.argument("score", IntegerArgumentType.integer(1, 5))
								.executes(BuildBattleMod::cast)))
				.then(Commands.literal("leaderboard")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.executes(BuildBattleMod::leaderboard))
				.then(Commands.literal("final_leaderboard")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.executes(BuildBattleMod::finalLeaderboard))
				.then(Commands.argument("player", EntityArgument.player())
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.executes(BuildBattleMod::startVote)));
	}

	private static RequiredArgumentBuilder<CommandSourceStack, String> colorChain(int index) {
		RequiredArgumentBuilder<CommandSourceStack, String> node =
				Commands.argument("color" + index, StringArgumentType.word())
						.suggests((c, b) -> SharedSuggestionProvider.suggest(ArenaManager.COLORS.stream(), b));
		if (index >= 2) node.executes(BuildBattleMod::setup);
		if (index < 8) node.then(colorChain(index + 1));
		return node;
	}

	private static int reply(CommandSourceStack source, Result r) {
		if (r.ok()) {
			source.sendSuccess(() -> Component.literal(r.message()), false);
			return 1;
		}
		source.sendFailure(Component.literal(r.message()));
		return 0;
	}

	private static int setup(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		CommandSourceStack source = ctx.getSource();
		ServerPlayer player = source.getPlayerOrException();

		List<String> colors = new ArrayList<>();
		for (int i = 1; i <= 8; i++) {
			try {
				colors.add(StringArgumentType.getString(ctx, "color" + i));
			} catch (IllegalArgumentException e) {
				break;
			}
		}
		for (String c : colors) {
			if (!ArenaManager.COLORS.contains(c)) {
				source.sendFailure(Component.literal("Unknown color '" + c + "'. Options: "
						+ String.join(", ", ArenaManager.COLORS)));
				return 0;
			}
		}
		if (new HashSet<>(colors).size() != colors.size()) {
			source.sendFailure(Component.literal("Use each color only once."));
			return 0;
		}
		return reply(source, ArenaManager.setup(source.getServer(), player, colors));
	}

	private static int assign(CommandContext<CommandSourceStack> ctx) {
		return reply(ctx.getSource(), ArenaManager.assign(ctx.getSource().getServer()));
	}

	private static int topic(CommandContext<CommandSourceStack> ctx) {
		// the topic screen escapes quotes, so take the backslashes back out
		String text = StringArgumentType.getString(ctx, "text")
				.replace("\\\"", "\"").replace("\\'", "'").replace("\\\\", "\\");
		return reply(ctx.getSource(), ArenaManager.setTopic(ctx.getSource().getServer(), text));
	}

	private static int giveWand(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		CommandSourceStack source = ctx.getSource();
		ServerPlayer player = source.getPlayerOrException();
		if (ZoneManager.giveWand(source.getServer(), player)) {
			source.sendSuccess(() -> Component.literal(
					"Right-click two corners with the wand, then run /setzone confirm."), false);
			return 1;
		}
		source.sendFailure(Component.literal("Could not give the wand."));
		return 0;
	}

	private static int zoneConfirm(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer player = ctx.getSource().getPlayerOrException();
		return reply(ctx.getSource(), ZoneManager.confirm(ctx.getSource().getServer(), player));
	}

	private static int zoneArena(CommandContext<CommandSourceStack> ctx) {
		return reply(ctx.getSource(), ZoneManager.arenaZone(ctx.getSource().getServer()));
	}

	private static int zoneList(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		for (String line : ZoneManager.listLines(source.getServer())) {
			source.sendSuccess(() -> Component.literal(line), false);
		}
		return 1;
	}

	private static int zoneRemove(CommandContext<CommandSourceStack> ctx) {
		int id = IntegerArgumentType.getInteger(ctx, "id");
		return reply(ctx.getSource(), ZoneManager.remove(ctx.getSource().getServer(), id));
	}

	private static int startVote(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
		return reply(ctx.getSource(), VoteManager.start(ctx.getSource().getServer(), target));
	}

	private static int cast(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer voter = ctx.getSource().getPlayerOrException();
		return reply(ctx.getSource(), VoteManager.cast(ctx.getSource().getServer(), voter,
				IntegerArgumentType.getInteger(ctx, "score")));
	}

	private static int leaderboard(CommandContext<CommandSourceStack> ctx) {
		CommandSourceStack source = ctx.getSource();
		for (String line : VoteManager.leaderboardLines()) {
			source.sendSuccess(() -> Component.literal(line), false);
		}
		return 1;
	}

	private static int finalLeaderboard(CommandContext<CommandSourceStack> ctx) {
		return reply(ctx.getSource(), VoteManager.finalLeaderboard(ctx.getSource().getServer()));
	}
}
