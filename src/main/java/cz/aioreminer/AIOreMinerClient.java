package cz.aioreminer;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.LinkedHashMap;
import java.util.Map;

public final class AIOreMinerClient implements ClientModInitializer {
    private static final Map<String, Boolean> ORES = new LinkedHashMap<>();
    private static boolean miningEnabled = false;
    private static KeyMapping openMenuKey;

    static {
        ORES.put("Coal", true);
        ORES.put("Iron", true);
        ORES.put("Copper", false);
        ORES.put("Gold", false);
        ORES.put("Redstone", false);
        ORES.put("Lapis Lazuli", false);
        ORES.put("Diamond", false);
        ORES.put("Emerald", false);
    }

    @Override
    public void onInitializeClient() {
        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("ai_ore_miner", "main")
        );
        openMenuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.ai_ore_miner.open_menu",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_O,
                category
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openMenuKey.consumeClick()) {
                if (client.player != null) {
                    client.gui.setScreen(new OreMinerScreen());
                }
            }
        });

        System.out.println("[AI Ore Miner] Client initialized. Press O to open the menu.");
    }

    private static final class OreMinerScreen extends Screen {
        private OreMinerScreen() {
            super(Component.literal("AI Ore Miner"));
        }

        @Override
        protected void init() {
            int left = this.width / 2 - 100;
            int top = this.height / 2 - 105;

            for (Map.Entry<String, Boolean> entry : ORES.entrySet()) {
                String oreName = entry.getKey();
                Button oreButton = Button.builder(oreLabel(oreName), button -> {
                    ORES.put(oreName, !ORES.get(oreName));
                    button.setMessage(oreLabel(oreName));
                }).bounds(left, top, 200, 20).build();
                this.addRenderableWidget(oreButton);
                top += 23;
            }

            top += 5;
            this.addRenderableWidget(Button.builder(
                    Component.literal(miningEnabled ? "Stop" : "Start"),
                    button -> {
                        miningEnabled = !miningEnabled;
                        button.setMessage(Component.literal(miningEnabled ? "Stop" : "Start"));
                    }
            ).bounds(left, top, 98, 22).build());

            this.addRenderableWidget(Button.builder(
                    Component.literal("Close"),
                    button -> this.onClose()
            ).bounds(left + 102, top, 98, 22).build());
        }

        private static Component oreLabel(String oreName) {
            return Component.literal((ORES.get(oreName) ? "[ON] " : "[OFF] ") + oreName);
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }
    }
}
