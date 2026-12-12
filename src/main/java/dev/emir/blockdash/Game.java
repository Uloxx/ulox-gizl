package dev.emir.blockdash;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

/**
 * Tek bir Block Dash oyunu (practice veya 1v1 duel).
 *
 * Arena gokyuzunde (Y=230) otomatik kurulur: duz bir platform ve uzerine dogru ilerleyen duvarlar.
 * Duvarlarin bosluklarindan gec, duvar seni iterek platformdan atmaya calisir.
 */
final class Game {
	enum Mode { PRACTICE, DUEL }

	private enum Phase { COUNTDOWN, RUNNING, BETWEEN }

	/** Platform genisligi (x) ve uzunlugu (z), duvar yuksekligi, platform Y seviyesi. */
	static final int W = 13;
	static final int L = 27;
	static final int H = 5;
	static final int FLOOR_Y = 230;

	private static final int GRACE_TICKS = 50;      // ilk duvardan once bekleme
	private static final int SPAWN_EVERY = 10;      // kac adimda bir yeni duvar
	private static final int COUNTDOWN_TICKS = 80;  // 4 saniye geri sayim
	private static final int BETWEEN_TICKS = 70;    // duel round arasi bekleme

	private static final Map<UUID, Integer> BEST = new HashMap<>();

	private static final BlockState AIR = Blocks.AIR.defaultBlockState();
	private static final BlockState FLOOR_A = Blocks.WHITE_CONCRETE.defaultBlockState();
	private static final BlockState FLOOR_B = Blocks.LIGHT_GRAY_CONCRETE.defaultBlockState();
	private static final BlockState[] WALL_COLORS = {
		Blocks.RED_CONCRETE.defaultBlockState(),
		Blocks.ORANGE_CONCRETE.defaultBlockState(),
		Blocks.YELLOW_CONCRETE.defaultBlockState(),
		Blocks.LIME_CONCRETE.defaultBlockState(),
		Blocks.LIGHT_BLUE_CONCRETE.defaultBlockState(),
		Blocks.MAGENTA_CONCRETE.defaultBlockState()
	};

	private record Saved(double x, double y, double z, float yRot, float xRot, GameType type) { }

	private static final class Wall {
		int z;
		final int type; // 0 = delikli duvar, 1 = alçak çit (üstünden zıpla)
		final int gx;
		final int gw;
		final BlockState block;

		Wall(int z, int type, int gx, int gw, BlockState block) {
			this.z = z;
			this.type = type;
			this.gx = gx;
			this.gw = gw;
			this.block = block;
		}
	}

	private final MinecraftServer server;
	private final ServerLevel level;
	private final Mode mode;
	private final List<UUID> players = new ArrayList<>();
	private final Map<UUID, Saved> saved = new HashMap<>();
	private final Set<UUID> alive = new HashSet<>();
	private final Map<UUID, Integer> wins = new HashMap<>();
	private final List<Wall> walls = new ArrayList<>();
	private final Random random = new Random();
	private final int ox;
	private final int oz;

	private Phase phase = Phase.COUNTDOWN;
	private int countdown;
	private int pause;
	private int elapsed;
	private int stepTimer;
	private int sinceSpawn;
	private boolean finished;

	/** Arena bos degilse null doner (oyunu baslatmaz). */
	static Game tryCreate(MinecraftServer server, Mode mode, ServerPlayer host, ServerPlayer opponent) {
		int ox = (int) Math.floor(host.getX()) - W / 2;
		int oz = (int) Math.floor(host.getZ()) - L / 2;
		if (!areaClear(server.overworld(), ox, oz)) {
			return null;
		}
		return new Game(server, mode, host, opponent, ox, oz);
	}

	private Game(MinecraftServer server, Mode mode, ServerPlayer host, ServerPlayer opponent, int ox, int oz) {
		this.server = server;
		this.level = server.overworld();
		this.mode = mode;
		this.ox = ox;
		this.oz = oz;

		addPlayer(host);
		if (opponent != null) {
			addPlayer(opponent);
		}

		buildPlatform();
		broadcast(mode == Mode.PRACTICE
			? "Block Dash practice basliyor! Duvarlardaki bosluklardan gec, platformdan dusme."
			: "Block Dash 1v1 basliyor! Ilk 2 round alan kazanir.");
		beginRound();
	}

	private void addPlayer(ServerPlayer p) {
		players.add(p.getUUID());
		GameType type = p.isCreative() ? GameType.CREATIVE : (p.isSpectator() ? GameType.SPECTATOR : GameType.SURVIVAL);
		saved.put(p.getUUID(), new Saved(p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot(), type));
	}

	boolean isFinished() {
		return finished;
	}

	// ---------------------------------------------------------------- tick

	void tick() {
		if (finished) {
			return;
		}
		switch (phase) {
			case COUNTDOWN -> tickCountdown();
			case RUNNING -> tickRunning();
			case BETWEEN -> {
				pause--;
				if (pause <= 0) {
					beginRound();
				}
			}
		}
	}

	private void tickCountdown() {
		countdown--;
		if (countdown > 0 && countdown % 20 == 0) {
			overlayAll("Başlıyor: " + (countdown / 20));
		}
		if (countdown <= 0) {
			phase = Phase.RUNNING;
			overlayAll("BAŞLA!");
		}
	}

	private void tickRunning() {
		elapsed++;

		for (UUID id : new ArrayList<>(alive)) {
			ServerPlayer p = player(id);
			if (p == null || !p.isAlive() || p.getY() < FLOOR_Y - 5) {
				eliminate(id, p);
			}
		}
		if (checkRoundEnd()) {
			return;
		}

		if (elapsed >= GRACE_TICKS) {
			stepTimer++;
			int interval = Math.max(2, 6 - elapsed / 240); // her 12 saniyede biraz hizlanir
			if (stepTimer >= interval) {
				stepTimer = 0;
				stepWalls();
				sinceSpawn++;
				if (sinceSpawn >= SPAWN_EVERY) {
					sinceSpawn = 0;
					spawnWall();
				}
			}
		}

		if (elapsed % 4 == 0) {
			String text = "Süre: " + seconds(elapsed) + " sn";
			for (UUID id : alive) {
				ServerPlayer p = player(id);
				if (p != null) {
					p.sendOverlayMessage(Component.literal(text));
				}
			}
		}
	}

	// ---------------------------------------------------------------- rounds

	private void beginRound() {
		clearWalls();
		alive.clear();
		elapsed = 0;
		stepTimer = 0;
		sinceSpawn = SPAWN_EVERY - 1; // ilk adimda ilk duvar cikar
		countdown = COUNTDOWN_TICKS;
		phase = Phase.COUNTDOWN;

		int index = 0;
		for (UUID id : players) {
			ServerPlayer p = player(id);
			if (p == null || !p.isAlive()) {
				continue;
			}
			alive.add(id);
			p.setGameMode(GameType.ADVENTURE);
			double x = mode == Mode.PRACTICE ? ox + W / 2.0 : (index == 0 ? ox + 3.5 : ox + 9.5);
			teleport(p, x, FLOOR_Y + 1, oz + 9.5, 180.0F, 0.0F, Vec3.ZERO);
			index++;
		}

		if (alive.size() < (mode == Mode.DUEL ? 2 : 1)) {
			broadcast("Oyuncular eksik, Block Dash bitiriliyor.");
			finish();
		}
	}

	private void eliminate(UUID id, ServerPlayer p) {
		alive.remove(id);
		if (p == null) {
			return;
		}
		p.sendSystemMessage(Component.literal("Düştün! Süre: " + seconds(elapsed) + " sn"));
		if (mode == Mode.DUEL) {
			// izleyici olarak platformun ustune al
			p.setGameMode(GameType.SPECTATOR);
			teleport(p, ox + W / 2.0, FLOOR_Y + 8, oz + L / 2.0, 180.0F, 30.0F, Vec3.ZERO);
		}
	}

	/** Round bittiyse true doner. */
	private boolean checkRoundEnd() {
		if (mode == Mode.PRACTICE) {
			if (!alive.isEmpty()) {
				return false;
			}
			UUID id = players.get(0);
			Integer best = BEST.get(id);
			boolean record = best == null || elapsed > best;
			if (record) {
				BEST.put(id, elapsed);
			}
			ServerPlayer p = player(id);
			if (p != null) {
				p.sendSystemMessage(Component.literal(
					"Practice bitti! Süren: " + seconds(elapsed) + " sn"
						+ (record ? "  (yeni rekor!)" : "  (en iyi: " + seconds(best) + " sn)")));
			}
			finish();
			return true;
		}

		if (alive.size() > 1) {
			return false;
		}
		if (alive.isEmpty()) {
			broadcast("Berabere! Round tekrar oynanacak.");
			phase = Phase.BETWEEN;
			pause = BETWEEN_TICKS;
			return true;
		}

		UUID winner = alive.iterator().next();
		int score = wins.merge(winner, 1, Integer::sum);
		ServerPlayer w = player(winner);
		String name = w == null ? "Oyuncu" : w.getName().getString();
		broadcast(name + " roundu aldı! Skor: " + scoreLine());
		if (score >= 2) {
			broadcast(name + " maçı kazandı!");
			finish();
		} else {
			phase = Phase.BETWEEN;
			pause = BETWEEN_TICKS;
		}
		return true;
	}

	private String scoreLine() {
		StringBuilder sb = new StringBuilder();
		for (UUID id : players) {
			ServerPlayer p = player(id);
			String name = p == null ? "?" : p.getName().getString();
			if (sb.length() > 0) {
				sb.append("  -  ");
			}
			sb.append(name).append(" ").append(wins.getOrDefault(id, 0));
		}
		return sb.toString();
	}

	/** Oyunu bitirir: oyunculari eski yerlerine ve moduna geri koyar, arenayi siler. */
	void finish() {
		if (finished) {
			return;
		}
		finished = true;
		for (UUID id : players) {
			ServerPlayer p = player(id);
			Saved s = saved.get(id);
			if (p == null || s == null) {
				continue;
			}
			p.setGameMode(s.type());
			teleport(p, s.x(), s.y(), s.z(), s.yRot(), s.xRot(), Vec3.ZERO);
			p.fallDistance = 0;
		}
		clearArena();
	}

	// ---------------------------------------------------------------- walls

	private void spawnWall() {
		int gw = elapsed < 600 ? 3 : 2;
		int gx = random.nextInt(W - gw + 1);
		int type = (elapsed > 200 && random.nextInt(4) == 0) ? 1 : 0;
		BlockState block = WALL_COLORS[random.nextInt(WALL_COLORS.length)];
		Wall wall = new Wall(oz - 3, type, gx, gw, block);
		walls.add(wall);
		setColumn(wall, wall.z, wall.block);
	}

	private void stepWalls() {
		for (Wall wall : walls) {
			int nz = wall.z + 1;
			pushPlayers(wall, nz);
			setColumn(wall, wall.z, AIR);
			wall.z = nz;
			setColumn(wall, nz, wall.block);
		}
		walls.removeIf(wall -> {
			if (wall.z > oz + L + 2) {
				setColumn(wall, wall.z, AIR);
				return true;
			}
			return false;
		});
	}

	/** Duvarin yeni sutunuyla cakisan oyunculari duvarin onune iter. */
	private void pushPlayers(Wall wall, int nz) {
		for (UUID id : alive) {
			ServerPlayer p = player(id);
			if (p == null) {
				continue;
			}
			double px = p.getX();
			double py = p.getY();
			double pz = p.getZ();

			int zLo = (int) Math.floor(pz - 0.3);
			int zHi = (int) Math.floor(pz + 0.3);
			if (nz < zLo || nz > zHi) {
				continue;
			}
			int xLo = (int) Math.floor(px - 0.3) - ox;
			int xHi = (int) Math.floor(px + 0.3) - ox;
			int yLo = (int) Math.floor(py + 0.4);
			int yHi = (int) Math.floor(py + 1.79);

			boolean hit = false;
			for (int x = xLo; x <= xHi && !hit; x++) {
				for (int y = yLo; y <= yHi; y++) {
					if (isSolid(wall, x, y - FLOOR_Y)) {
						hit = true;
						break;
					}
				}
			}
			if (hit) {
				teleport(p, px, py, nz + 1.31, p.getYRot(), p.getXRot(), p.getDeltaMovement());
			}
		}
	}

	private static boolean isSolid(Wall wall, int relX, int row) {
		if (relX < 0 || relX >= W || row < 1 || row > H) {
			return false;
		}
		if (wall.type == 1) {
			return row == 1;
		}
		boolean inGap = relX >= wall.gx && relX < wall.gx + wall.gw && row <= 3;
		return !inGap;
	}

	private void setColumn(Wall wall, int z, BlockState state) {
		for (int x = 0; x < W; x++) {
			for (int row = 1; row <= H; row++) {
				if (isSolid(wall, x, row)) {
					level.setBlock(new BlockPos(ox + x, FLOOR_Y + row, z), state, Block.UPDATE_ALL);
				}
			}
		}
	}

	private void clearWalls() {
		for (Wall wall : walls) {
			setColumn(wall, wall.z, AIR);
		}
		walls.clear();
	}

	// ---------------------------------------------------------------- arena

	private void buildPlatform() {
		for (int x = 0; x < W; x++) {
			for (int z = 0; z < L; z++) {
				BlockState state = ((x + z) % 2 == 0) ? FLOOR_A : FLOOR_B;
				level.setBlock(new BlockPos(ox + x, FLOOR_Y, oz + z), state, Block.UPDATE_ALL);
			}
		}
	}

	private void clearArena() {
		for (int x = 0; x < W; x++) {
			for (int y = FLOOR_Y; y <= FLOOR_Y + H; y++) {
				for (int z = oz - 4; z <= oz + L + 3; z++) {
					BlockPos pos = new BlockPos(ox + x, y, z);
					if (!level.getBlockState(pos).isAir()) {
						level.setBlock(pos, AIR, Block.UPDATE_ALL);
					}
				}
			}
		}
	}

	/** Arena alaninda bizim bloklarimizdan baska bir sey varsa false. */
	private static boolean areaClear(ServerLevel level, int ox, int oz) {
		for (int x = 0; x < W; x++) {
			for (int y = FLOOR_Y; y <= FLOOR_Y + H; y++) {
				for (int z = oz - 4; z <= oz + L + 3; z++) {
					BlockState state = level.getBlockState(new BlockPos(ox + x, y, z));
					if (!state.isAir() && !isOurs(state)) {
						return false;
					}
				}
			}
		}
		return true;
	}

	private static boolean isOurs(BlockState state) {
		if (state.is(Blocks.WHITE_CONCRETE) || state.is(Blocks.LIGHT_GRAY_CONCRETE)) {
			return true;
		}
		for (BlockState color : WALL_COLORS) {
			if (state.is(color.getBlock())) {
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- helpers

	private ServerPlayer player(UUID id) {
		return server.getPlayerList().getPlayer(id);
	}

	private void teleport(ServerPlayer p, double x, double y, double z, float yRot, float xRot, Vec3 delta) {
		p.teleport(new TeleportTransition(level, new Vec3(x, y, z), delta, yRot, xRot, TeleportTransition.DO_NOTHING));
	}

	private void broadcast(String text) {
		for (UUID id : players) {
			ServerPlayer p = player(id);
			if (p != null) {
				p.sendSystemMessage(Component.literal(text));
			}
		}
	}

	private void overlayAll(String text) {
		for (UUID id : players) {
			ServerPlayer p = player(id);
			if (p != null) {
				p.sendOverlayMessage(Component.literal(text));
			}
		}
	}

	private static String seconds(int ticks) {
		return String.format(Locale.ROOT, "%.1f", ticks / 20.0);
	}
}
