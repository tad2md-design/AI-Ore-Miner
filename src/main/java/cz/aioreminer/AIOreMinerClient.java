package cz.aioreminer;

import net.fabricmc.api.ClientModInitializer;

public final class AIOreMinerClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        System.out.println("[AI Ore Miner] Loaded. This is the initial client scaffold.");
    }
}
