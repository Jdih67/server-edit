package dev.serveredit;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

final class EditMode {
	private static final int BOX = 12;
	private static final int GAP = 6;
	private static final int SCROLL_EDGE = 16;

	final JoinMultiplayerScreen screen;
	private final Minecraft client;
	private final Set<ServerData> selected = Collections.newSetFromMap(new IdentityHashMap<>());

	private Button editButton;
	private Button allButton;
	private Button deleteButton;

	private boolean editing;
	private boolean dragging;
	private boolean dragValue;   // true = dragging ticks boxes, false = unticks
	private double lastContentY; // mouse position measured inside the scrolled list
	private long lastFrame;

	EditMode(Minecraft client, JoinMultiplayerScreen screen) {
		this.client = client;
		this.screen = screen;
	}

	/** Called after every init or resize, because Fabric resets screen events then. */
	void attach() {
		dragging = false;
		if (editButton != null) {
			Screens.getButtons(screen).remove(editButton);
			Screens.getButtons(screen).remove(allButton);
			Screens.getButtons(screen).remove(deleteButton);
		}

		editButton = Button.builder(Component.literal("Edit"), b -> toggle()).bounds(6, 6, 44, 20).build();
		allButton = Button.builder(Component.literal("All"), b -> toggleAll()).bounds(54, 6, 40, 20).build();
		deleteButton = Button.builder(Component.literal("Delete"), b -> confirmDelete()).bounds(0, 6, 88, 20).build();
		Screens.getButtons(screen).add(editButton);
		Screens.getButtons(screen).add(allButton);
		// Sits on the right so it never covers the list.
		deleteButton.setPosition(screen.width - 94, 6);
		Screens.getButtons(screen).add(deleteButton);
		refreshButtons();

		ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> !onClick(event.x(), event.y(), event.button()));
		ScreenMouseEvents.allowMouseRelease(screen).register((s, event) -> {
			if (event.button() != 0 || !dragging) return true;
			dragging = false;
			return false;
		});
		// 256 = Escape, 257/335 = Enter, 264/265 = arrow keys
		ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> {
			if (!editing) return true;
			int key = event.key();
			if (key == 256) {
				toggle();
				return false;
			}
			return key != 257 && key != 335 && key != 264 && key != 265;
		});
		ScreenEvents.afterRender(screen).register((s, graphics, mouseX, mouseY, delta) -> render(graphics, mouseY));
	}

	private ServerSelectionList list() {
		for (GuiEventListener child : screen.children()) {
			if (child instanceof ServerSelectionList list) return list;
		}
		return null;
	}

	private List<ServerSelectionList.OnlineServerEntry> rows() {
		List<ServerSelectionList.OnlineServerEntry> rows = new ArrayList<>();
		ServerSelectionList list = list();
		if (list == null) return rows;
		for (Object entry : list.children()) {
			// LAN worlds are a different entry type and cannot be deleted.
			if (entry instanceof ServerSelectionList.OnlineServerEntry row) rows.add(row);
		}
		return rows;
	}

	private void toggle() {
		editing = !editing;
		dragging = false;
		selected.clear();
		ServerSelectionList list = list();
		if (editing && list != null) list.setSelected(null); // greys out Join/Edit/Delete
		refreshButtons();
	}

	private void toggleAll() {
		List<ServerSelectionList.OnlineServerEntry> rows = rows();
		if (selected.size() == rows.size()) {
			selected.clear();
		} else {
			rows.forEach(row -> selected.add(row.getServerData()));
		}
		refreshButtons();
	}

	private void refreshButtons() {
		editButton.setMessage(Component.literal(editing ? "Done" : "Edit"));
		allButton.visible = editing;
		deleteButton.visible = editing;
		deleteButton.active = !selected.isEmpty();
		deleteButton.setMessage(Component.literal("Delete (" + selected.size() + ")"));
	}

	/** Returns true if the click was used by edit mode. */
	private boolean onClick(double x, double y, int button) {
		ServerSelectionList list = list();
		if (!editing || list == null || y < list.getY() || y >= list.getBottom()) return false;

		for (ServerSelectionList.OnlineServerEntry row : rows()) {
			boolean insideX = x >= row.getX() - BOX - GAP && x < row.getX() + row.getWidth();
			boolean insideY = y >= row.getY() && y < row.getY() + row.getHeight();
			if (!insideX || !insideY) continue;

			if (button == 0) {
				dragging = true;
				dragValue = !selected.contains(row.getServerData());
				lastContentY = y + list.scrollAmount();
				lastFrame = System.nanoTime();
				set(row.getServerData(), dragValue);
			}
			return true;
		}
		return false; // scrollbar and empty space behave as usual
	}

	private void set(ServerData server, boolean value) {
		if (value) selected.add(server);
		else selected.remove(server);
		refreshButtons();
	}

	private void updateDrag(ServerSelectionList list, int mouseY) {
		long now = System.nanoTime();
		double seconds = Math.min((now - lastFrame) / 1.0e9, 0.1);
		lastFrame = now;

		// Scroll when the mouse is held near the top or bottom of the list.
		if (mouseY < list.getY() + SCROLL_EDGE) {
			list.setScrollAmount(list.scrollAmount() - 250 * seconds);
		} else if (mouseY > list.getBottom() - SCROLL_EDGE) {
			list.setScrollAmount(list.scrollAmount() + 250 * seconds);
		}

		double clampedY = Math.max(list.getY(), Math.min(mouseY, list.getBottom() - 1));
		double contentY = clampedY + list.scrollAmount();
		double from = Math.min(lastContentY, contentY);
		double to = Math.max(lastContentY, contentY);
		lastContentY = contentY;

		// Select everything passed over since the last frame, so fast drags skip nothing.
		for (ServerSelectionList.OnlineServerEntry row : rows()) {
			double top = row.getY() + list.scrollAmount();
			if (to >= top && from < top + row.getHeight()) set(row.getServerData(), dragValue);
		}
	}

	private void render(GuiGraphics graphics, int mouseY) {
		ServerSelectionList list = list();
		if (!editing || list == null) return;
		if (dragging) updateDrag(list, mouseY);

		graphics.enableScissor(0, list.getY(), screen.width, list.getBottom());
		for (ServerSelectionList.OnlineServerEntry row : rows()) {
			int x = row.getX() - BOX - GAP;
			int y = row.getY() + (row.getHeight() - BOX) / 2;
			boolean ticked = selected.contains(row.getServerData());

			graphics.fill(x, y, x + BOX, y + BOX, 0xFFFFFFFF);
			graphics.fill(x + 1, y + 1, x + BOX - 1, y + BOX - 1, ticked ? 0xFF2E9E44 : 0xFF000000);
			if (ticked) {
				// A small pixel-art tick
				int[][] pixels = {{2, 5}, {3, 6}, {4, 7}, {5, 6}, {6, 5}, {7, 4}, {8, 3}};
				for (int[] p : pixels) {
					graphics.fill(x + p[0], y + p[1], x + p[0] + 2, y + p[1] + 2, 0xFFFFFFFF);
				}
			}
		}
		graphics.disableScissor();
	}

	private void confirmDelete() {
		if (selected.isEmpty()) return;
		dragging = false;
		client.setScreen(new ConfirmScreen(
				confirmed -> {
					if (confirmed) delete();
					client.setScreen(screen);
				},
				Component.literal("Delete " + selected.size() + " server(s)?"),
				Component.literal("They will be removed from your server list for good.")));
	}

	private void delete() {
		ServerList servers = screen.getServers();
		selected.forEach(servers::remove);
		servers.save();
		selected.clear();
		editing = false;
		ServerSelectionList list = list();
		if (list != null) {
			list.setSelected(null);
			list.updateOnlineServers(servers);
		}
	}
}
