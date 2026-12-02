package com.buildbattle;

import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.phys.BlockHitResult;

import java.util.Locale;

/** The Build Battle Pipe: a green warp pipe block. Right-click it (or right-click with it in hand) to reveal the topic. */
public final class PipeBlocks {
	public static Block PIPE;
	public static BlockItem PIPE_ITEM;

	private static long topicCounter;
	private static long lastReveal = -1000;

	private PipeBlocks() {}

	public static void register() {
		Identifier id = Identifier.fromNamespaceAndPath(BuildBattleMod.MOD_ID, "build_battle_pipe");

		// unbreakable in survival, and see-through around the pipe's shape
		PIPE = Registry.register(BuiltInRegistries.BLOCK, id,
				new Block(BlockBehaviour.Properties.of()
						.strength(-1.0F, 3600000.0F)
						.noOcclusion()
						.setId(ResourceKey.create(Registries.BLOCK, id))));
		PIPE_ITEM = Registry.register(BuiltInRegistries.ITEM, id,
				new BlockItem(PIPE, new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id))));

		// put it in the Operator Utilities creative tab (only shown to ops)
		ResourceKey<CreativeModeTab> opTab = ResourceKey.create(Registries.CREATIVE_MODE_TAB,
				Identifier.fromNamespaceAndPath("minecraft", "op_blocks"));
		CreativeModeTabEvents.modifyOutputEvent(opTab).register(output -> output.accept(PIPE_ITEM));
	}

	/** Right-click on a placed pipe: the topic appears. Shift + right-click (ops): the set-topic screen. */
	public static InteractionResult useBlock(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
		if (PIPE == null || !level.getBlockState(hit.getBlockPos()).is(PIPE)) return InteractionResult.PASS;

		// the pipe always "uses up" the click, so a held block is never placed
		if (hand != InteractionHand.MAIN_HAND) return InteractionResult.SUCCESS;

		if (player instanceof ServerPlayer sp) {
			MinecraftServer server = BuildBattleMod.serverOf(sp);
			if (sp.isShiftKeyDown() && BuildBattleMod.isOp(sp)) {
				ArenaManager.openTopicDialog(server, sp);
			} else {
				BlockPos pos = hit.getBlockPos();
				reveal(server, BuildBattleMod.dimId(level.dimension().toString()),
						pos.getX() + 0.5, pos.getY() + 1.4, pos.getZ() + 0.5);
			}
		}
		return InteractionResult.SUCCESS;
	}

	/** Right-click in the air with the pipe item in your hand: the same, above you. */
	public static InteractionResult useItem(Player player, Level level, InteractionHand hand) {
		if (PIPE_ITEM == null || !player.getItemInHand(hand).is(PIPE_ITEM)) return InteractionResult.PASS;
		if (hand != InteractionHand.MAIN_HAND) return InteractionResult.SUCCESS;

		if (player instanceof ServerPlayer sp) {
			MinecraftServer server = BuildBattleMod.serverOf(sp);
			if (sp.isShiftKeyDown() && BuildBattleMod.isOp(sp)) {
				ArenaManager.openTopicDialog(server, sp);
			} else {
				reveal(server, BuildBattleMod.dimId(level.dimension().toString()),
						sp.getX(), sp.getY() + 2.5, sp.getZ());
			}
		}
		return InteractionResult.SUCCESS;
	}

	private static String transformation(double rise, double scale) {
		String s = String.format(Locale.ROOT, "%.3f", scale) + "f";
		return "transformation:{left_translation:[0f," + String.format(Locale.ROOT, "%.3f", rise)
				+ "f,0f],right_translation:[0f,0f,0f],left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],"
				+ "scale:[" + s + "," + s + "," + s + "]}";
	}

	/** A big title for everyone, fireworks, and a huge topic flying up into the sky, in the topic color. */
	private static void reveal(MinecraftServer server, String dimId, double x, double y, double z) {
		if (BuildBattleMod.ticks - lastReveal < 40) return; // wait for the last one to finish
		lastReveal = BuildBattleMod.ticks;

		ArenaManager.exists(server); // makes sure the saved topic is loaded
		String topic = ArenaManager.topic();
		String color = ArenaManager.topicColor();
		String text = topic.isEmpty() ? "NO TOPIC YET" : topic.toUpperCase(Locale.ROOT);
		String tag = "bbtopic" + (++topicCounter);
		String in = "execute in " + dimId + " run ";

		String at = BuildBattleMod.num(x) + " " + BuildBattleMod.num(y) + " " + BuildBattleMod.num(z);
		String high = BuildBattleMod.num(x) + " " + BuildBattleMod.num(y + 12) + " " + BuildBattleMod.num(z);

		// big title on every player's screen
		BuildBattleMod.ok(server, "title @a times 10 70 20");
		BuildBattleMod.ok(server, "title @a subtitle {text:\"BUILD BATTLE TOPIC\",color:\"gray\"}");
		BuildBattleMod.ok(server, "title @a title {text:\"" + BuildBattleMod.esc(text) + "\",color:\"" + color
				+ "\",bold:true}");

		// fireworks and the huge flying text (big enough to read from the ground, far below the pipe)
		BuildBattleMod.ok(server, in + "particle minecraft:firework " + at + " 0.3 0.6 0.3 0.12 50 force");
		BuildBattleMod.ok(server, in + "playsound minecraft:entity.firework_rocket.blast master @a " + at + " 4 1");

		BuildBattleMod.ok(server, in + "summon minecraft:text_display " + at
				+ " {Tags:[\"buildbattle_topic\",\"" + tag + "\"],billboard:\"center\",interpolation_duration:80,"
				+ "view_range:4.0f," + transformation(0, 8)
				+ ",text:{text:\"" + BuildBattleMod.esc(text) + "\",color:\"" + color + "\",bold:true}}");

		BuildBattleMod.schedule(2, "data merge entity @e[tag=" + tag + ",limit=1] {start_interpolation:0,"
				+ "interpolation_duration:80," + transformation(25, 8) + "}");
		BuildBattleMod.schedule(40, in + "particle minecraft:firework " + high + " 2 2 2 0.1 60 force");
		BuildBattleMod.schedule(110, "kill @e[tag=" + tag + "]");
	}
}
