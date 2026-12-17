package dev.serveredit;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;

public class ServerEditClient implements ClientModInitializer {
	private EditMode editMode;

	@Override
	public void onInitializeClient() {
		ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
			if (!(screen instanceof JoinMultiplayerScreen multiplayer)) return;

			// Keep the selection when the same screen is only resized.
			if (editMode == null || editMode.screen != multiplayer) {
				editMode = new EditMode(client, multiplayer);
			}
			editMode.attach();
		});
	}
}
