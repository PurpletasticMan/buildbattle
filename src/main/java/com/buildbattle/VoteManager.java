package com.buildbattle;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Voting on one person's build at a time (1 to 10 stars), and the leaderboards. Votes are kept until the server restarts. */
public final class VoteManager {
	private static UUID target;
	private static final Map<UUID, Map<UUID, Integer>> ALL = new LinkedHashMap<>();
	private static final Map<UUID, String> NAMES = new HashMap<>();

	private static final String[] MEDALS = {"#FFD700", "#C0C0C0", "#CD7F32"};

	private record Row(UUID id, String name, int total, int count) {
		double avg() {
			return count == 0 ? 0 : (double) total / count;
		}
	}

	private VoteManager() {}

	/** An op picks whose build everyone votes on. */
	public static BuildBattleMod.Result start(MinecraftServer server, ServerPlayer judged) {
		UUID id = judged.getUUID();
		String name = judged.getName().getString();
		target = id;
		NAMES.put(id, name);
		ALL.computeIfAbsent(id, k -> new HashMap<>());

		BuildBattleMod.ok(server, "title @a times 10 60 20");
		BuildBattleMod.ok(server, "title @a subtitle {text:\"" + BuildBattleMod.esc(name) + "\",color:\""
				+ ArenaManager.plotHex(id) + "\"}");
		BuildBattleMod.ok(server, "title @a title {text:\"Now voting\",color:\"gold\",bold:true}");

		int sent = 0;
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (p.getUUID().equals(id)) continue; // the person being judged does not vote
			openDialog(server, p, name, ArenaManager.plotHex(id));
			sent++;
		}
		return new BuildBattleMod.Result(true, "Voting for " + name + ": " + sent + " players got the vote screen.");
	}

	/** "Vote" title, the head of the person being voted on, and ten stars. */
	private static void openDialog(MinecraftServer server, ServerPlayer voter, String name, String hex) {
		String head = "{type:\"minecraft:item\",item:{id:\"minecraft:player_head\",count:1,"
				+ "components:{\"minecraft:profile\":\"" + BuildBattleMod.esc(name) + "\"}},"
				+ "width:64,height:64,show_decorations:false,show_tooltip:false}";
		String nameLine = "{type:\"minecraft:plain_message\",contents:{text:\"" + BuildBattleMod.esc(name)
				+ "\",color:\"" + hex + "\",bold:true}}";

		StringBuilder actions = new StringBuilder("[");
		for (int i = 1; i <= 10; i++) {
			if (i > 1) actions.append(",");
			actions.append("{label:{text:\"\u2605").append(i).append("\",color:\"gold\"},width:38,")
					.append("tooltip:{text:\"Give ").append(i).append(" out of 10\"},")
					.append("action:{type:\"minecraft:run_command\",command:\"vote cast ").append(i).append("\"}}");
		}
		actions.append("]");

		BuildBattleMod.ok(server, "dialog show " + voter.getUUID()
				+ " {type:\"minecraft:multi_action\",title:{text:\"Vote\",bold:true},"
				+ "can_close_with_escape:true,columns:10,after_action:\"close\","
				+ "body:[" + head + "," + nameLine + "],actions:" + actions + "}");
	}

	/** Called by the vote screen's stars (/vote cast <1-10>). */
	public static BuildBattleMod.Result cast(MinecraftServer server, ServerPlayer voter, int score) {
		if (target == null) return new BuildBattleMod.Result(false, "There is no vote going on right now.");
		if (voter.getUUID().equals(target)) {
			return new BuildBattleMod.Result(false, "You cannot vote for your own build.");
		}
		ALL.computeIfAbsent(target, k -> new HashMap<>()).put(voter.getUUID(), score);

		BuildBattleMod.ok(server, "title " + voter.getUUID() + " actionbar [{text:\"You voted \",color:\"gray\"},"
				+ "{text:\"" + score + "/10\",color:\"gold\",bold:true}]");
		return new BuildBattleMod.Result(true, "You voted " + score + "/10 for " + NAMES.get(target) + ".");
	}

	private static List<Row> rows() {
		List<Row> rows = new ArrayList<>();
		for (Map.Entry<UUID, Map<UUID, Integer>> e : ALL.entrySet()) {
			int total = 0;
			for (int v : e.getValue().values()) total += v;
			rows.add(new Row(e.getKey(), NAMES.getOrDefault(e.getKey(), "?"), total, e.getValue().size()));
		}
		rows.sort((a, b) -> a.total() != b.total()
				? Integer.compare(b.total(), a.total())
				: Double.compare(b.avg(), a.avg()));
		return rows;
	}

	public static List<String> leaderboardLines() {
		List<Row> rows = rows();
		List<String> out = new ArrayList<>();
		if (rows.isEmpty()) {
			out.add("No votes yet.");
			return out;
		}
		out.add("--- Vote leaderboard ---");
		int rank = 1;
		for (Row r : rows) {
			out.add("#" + rank + " " + r.name() + " - " + r.total() + " points (" + r.count()
					+ " votes, average " + String.format(Locale.ROOT, "%.1f", r.avg()) + "/10)");
			rank++;
		}
		return out;
	}

	/** Shows the final ranking to everyone, with a title for the winner. */
	public static BuildBattleMod.Result finalLeaderboard(MinecraftServer server) {
		List<Row> rows = rows();
		if (rows.isEmpty()) return new BuildBattleMod.Result(false, "No votes yet.");

		BuildBattleMod.ok(server, "tellraw @a {text:\"=== FINAL RESULTS ===\",color:\"gold\",bold:true}");
		int rank = 1;
		for (Row r : rows) {
			String color = rank <= 3 ? MEDALS[rank - 1] : "#AAAAAA";
			BuildBattleMod.ok(server, "tellraw @a [{text:\"#" + rank + " \",color:\"" + color + "\",bold:true},"
					+ "{text:\"" + BuildBattleMod.esc(r.name()) + "\",color:\"white\",bold:true},"
					+ "{text:\" - " + r.total() + " points\",color:\"gray\"}]");
			rank++;
		}

		Row winner = rows.get(0);
		BuildBattleMod.ok(server, "title @a times 10 80 20");
		BuildBattleMod.ok(server, "title @a subtitle {text:\"Build Battle winner\",color:\"yellow\"}");
		BuildBattleMod.ok(server, "title @a title {text:\"" + BuildBattleMod.esc(winner.name())
				+ "\",color:\"" + ArenaManager.plotHex(winner.id()) + "\",bold:true}");
		return new BuildBattleMod.Result(true, "Final results shown to everyone.");
	}
}
