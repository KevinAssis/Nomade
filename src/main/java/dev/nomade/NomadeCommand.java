package dev.nomade;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.permissions.PermissionsModule;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import java.util.UUID;

final class NomadeCommand extends AbstractPlayerCommand {
    private final NomadePlugin plugin;

    NomadeCommand(NomadePlugin plugin) {
        super("nomade", "Abre as configurações do Nômade para operadores");
        this.plugin = plugin;
        requireNoPermission();
    }

    static boolean isOperator(UUID player) {
        return PermissionsModule.get().getGroupsForUser(player).contains("hytale:Admin");
    }

    @Override
    protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef user, World world) {
        if (!isOperator(user.getUuid())) {
            context.sendMessage(Message.raw("Apenas operadores podem abrir as configurações do Nômade."));
            return;
        }
        var player = store.getComponent(ref, Player.getComponentType());
        if (player != null) player.getPageManager().openCustomPage(ref, store, new NomadeSettingsPage(user, plugin));
    }
}
