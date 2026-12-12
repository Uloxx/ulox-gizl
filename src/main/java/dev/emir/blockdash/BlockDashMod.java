package dev.emir.blockdash;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class BlockDashMod implements ModInitializer {
	public static final String MOD_ID = "blockdash";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	/** Su an oynanan oyun (ayni anda sadece bir tane). */
	private static Game current;

	@Override
	public void onInitialize() {
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
			dispatcher.register(Commands.literal("blockdash")
				.executes(ctx -> help(ctx.getSource()))
				.then(Commands.literal("practice")
					.executes(ctx -> startPractice(ctx.getSource())))
				.then(Commands.literal("duel")
					.then(Commands.argument("player", EntityArgument.player())
						.executes(ctx -> startDuel(ctx.getSource(), EntityArgument.getPlayer(ctx, "player")))))
				.then(Commands.literal("stop")
					.executes(ctx -> stop(ctx.getSource())))
			)
		);

		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (current != null) {
				try {
					current.tick();
				} catch (Exception e) {
					LOGGER.error("Block Dash hata verdi, oyun durduruluyor", e);
					current.finish();
				}
				if (current.isFinished()) {
					current = null;
				}
			}
		});

		LOGGER.info("Block Dash yuklendi. Komut: /blockdash");
	}

	private static int help(CommandSourceStack source) {
		source.sendSuccess(() -> Component.literal(
			"Block Dash: /blockdash practice  |  /blockdash duel <oyuncu>  |  /blockdash stop"), false);
		return 1;
	}

	private static int startPractice(CommandSourceStack source) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		if (!canStart(source, player)) {
			return 0;
		}
		return begin(source, Game.Mode.PRACTICE, player, null);
	}

	private static int startDuel(CommandSourceStack source, ServerPlayer other) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		if (player.getUUID().equals(other.getUUID())) {
			source.sendFailure(Component.literal("Kendinle duel yapamazsin, practice dene: /blockdash practice"));
			return 0;
		}
		if (!canStart(source, player) || !inOverworld(source, other)) {
			return 0;
		}
		return begin(source, Game.Mode.DUEL, player, other);
	}

	private static int begin(CommandSourceStack source, Game.Mode mode, ServerPlayer host, ServerPlayer other) {
		Game game = Game.tryCreate(source.getServer(), mode, host, other);
		if (game == null) {
			source.sendFailure(Component.literal("Burada (Y=230 civarinda) baska bloklar var. Biraz uzaklasip tekrar dene."));
			return 0;
		}
		current = game;
		return 1;
	}

	private static int stop(CommandSourceStack source) {
		if (current == null) {
			source.sendFailure(Component.literal("Su an oynanan bir Block Dash yok."));
			return 0;
		}
		current.finish();
		current = null;
		return 1;
	}

	private static boolean canStart(CommandSourceStack source, ServerPlayer player) {
		if (current != null) {
			source.sendFailure(Component.literal("Zaten bir Block Dash oyunu var. Once /blockdash stop yaz."));
			return false;
		}
		return inOverworld(source, player);
	}

	private static boolean inOverworld(CommandSourceStack source, ServerPlayer player) {
		if (player.level() != source.getServer().overworld()) {
			source.sendFailure(Component.literal("Block Dash sadece Overworld'de calisir."));
			return false;
		}
		return true;
	}
}
