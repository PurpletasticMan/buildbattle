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

/** Voting on one person's build at a time, and the leaderboards. (Votes are kept until the server restarts.) */
public final class VoteManager {
	private static UUID target;
	private static final Map<UUID, Map<UUID, Integer>> ALL = new LinkedHashMap<>();
	private static final Map<UUID, String> NAMES = new HashMap<>();

	private static final String[] LABELS = {"Terrible", "Bad", "OK", "Good", "Amazing"};
	private static final String[] LABEL_COLORS = {"dark_red", "red", "yellow", "green", "gold"};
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
			openDialog(server, p, name);
			sent++;
		}
		return new BuildBattleMod.Result(true, "Voting for " + name + ": " + sent + " players got the vote screen.");
	}

	private static void openDialog(MinecraftServer server, ServerPlayer voter, String name) {
		StringBuilder actions = new StringBuilder("[");
		for (int i = 0; i < LABELS.length; i++) {
			if (i > 0) actions.append(",");
			actions.append("{label:{text:\"").append(LABELS[i]).append(" (").append(i + 1)
					.append(")\",color:\"").append(LABEL_COLORS[i]).append("\"},")
					.append("action:{type:\"minecraft:run_command\",command:\"vote cast ").append(i + 1).append("\"}}");
		}
		actions.append("]");

		BuildBattleMod.ok(server, "dialog show " + voter.getUUID()
				+ " {type:\"minecraft:multi_action\",title:{text:\"Vote for " + BuildBattleMod.esc(name)
				+ "'s build\",color:\"gold\"},"
				+ "body:{type:\"minecraft:plain_message\",contents:\"Topic: " + BuildBattleMod.esc(ArenaManager.topic())
				+ "\"},can_close_with_escape:true,columns:1,after_action:\"close\",actions:" + actions + "}");
	}

	/** Called by the vote screen's buttons (/vote cast <1-5>). */
	public static BuildBattleMod.Result cast(MinecraftServer server, ServerPlayer voter, int score) {
		if (target == null) return new BuildBattleMod.Result(false, "There is no vote going on right now.");
		if (voter.getUUID().equals(target)) {
			return new BuildBattleMod.Result(false, "You cannot vote for your own build.");
		}
		ALL.computeIfAbsent(target, k -> new HashMap<>()).put(voter.getUUID(), score);

		BuildBattleMod.ok(server, "title " + voter.getUUID() + " actionbar [{text:\"You voted \",color:\"gray\"},"
				+ "{text:\"" + LABELS[score - 1] + "\",color:\"" + LABEL_COLORS[score - 1] + "\",bold:true}]");
		return new BuildBattleMod.Result(true, "You voted " + LABELS[score - 1] + " for " + NAMES.get(target) + ".");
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
					+ " votes, average " + String.format(Locale.ROOT, "%.1f", r.avg()) + ")");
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
