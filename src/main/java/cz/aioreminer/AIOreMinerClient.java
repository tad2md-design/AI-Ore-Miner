package cz.aioreminer;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;

public final class AIOreMinerClient implements ClientModInitializer {
    private static final Map<String, Boolean> ORES = new LinkedHashMap<>();
    private static boolean miningEnabled = false;
    private static boolean menuOpen = false;
    private static KeyMapping openMenuKey;
    private static BlockPos currentTarget;
    private static BlockPos miningTarget;
    private static int scanCooldown = 0;
    private static String status = "Stopped";
    private static List<BlockPos> currentPath = List.of();
    private static int pathIndex = 0;
    private static int pathCooldown = 0;

    static {
        ORES.put("Coal", false);
        ORES.put("Iron", false);
        ORES.put("Copper", false);
        ORES.put("Gold", false);
        ORES.put("Redstone", false);
        ORES.put("Lapis Lazuli", false);
        ORES.put("Diamond Ore (Classic)", true);
        ORES.put("Deepslate Diamond Ore", false);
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
                InputConstants.KEY_R,
                category
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openMenuKey.consumeClick()) {
                if (client.player != null) {
                    client.gui.setScreen(new OreMinerScreen());
                }
            }
            tickMiner(client);
        });

        System.out.println("[AI Ore Miner] Client initialized. Press R to open the menu.");
    }

    private static void tickMiner(Minecraft client) {
        if (client.player == null || client.level == null || client.gameMode == null) {
            releaseMovement(client);
            return;
        }

        if (!miningEnabled || client.isMultiplayerServer() || menuOpen) {
            releaseMovement(client);
            if (client.isMultiplayerServer() && miningEnabled) {
                status = "Singleplayer only";
            }
            return;
        }

        // A conservative safety check: stop rather than walk into nearby lava.
        if (lavaNearby(client)) {
            releaseMovement(client);
            client.gameMode.stopDestroyBlock();
            status = "Lava nearby - stopped for safety";
            return;
        }

        boolean targetInvalid = currentTarget == null ||
                !isSelectedOre(client.level.getBlockState(currentTarget)) ||
                client.level.getBlockState(currentTarget).isAir();
        if (targetInvalid) {
            currentTarget = findNearestOre(client);
            scanCooldown = 12;
            currentPath = List.of();
            pathIndex = 0;
            pathCooldown = 0;
        } else if (scanCooldown-- <= 0) {
            BlockPos candidate = findNearestOre(client);
            scanCooldown = 12;
            // Do not restart the route every scan tick when the target is unchanged.
            if (candidate != null && !candidate.equals(currentTarget)) {
                currentTarget = candidate;
                currentPath = List.of();
                pathIndex = 0;
                pathCooldown = 0;
            }
        }

        if (currentTarget == null) {
            releaseMovement(client);
            client.gameMode.stopDestroyBlock();
            status = "No selected ore nearby";
            return;
        }

        double dx = currentTarget.getX() + 0.5 - client.player.getX();
        double dy = currentTarget.getY() + 0.5 - (client.player.getY() + 1.0);
        double dz = currentTarget.getZ() + 0.5 - client.player.getZ();
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);

        float yaw = (float) (Math.toDegrees(Math.atan2(-dx, dz)));
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
        client.player.setYRot(yaw);
        client.player.setXRot(Math.max(-75.0F, Math.min(75.0F, pitch)));

        if (distance <= 4.4) {
            releaseMovement(client);
            if (!currentTarget.equals(miningTarget)) {
                client.gameMode.stopDestroyBlock();
                miningTarget = currentTarget;
                client.gameMode.startDestroyBlock(currentTarget, Direction.UP);
            } else {
                client.gameMode.continueDestroyBlock(currentTarget, Direction.UP);
            }
            status = "Mining " + oreName(client.level.getBlockState(currentTarget));
        } else {
            // Keep the current route while approaching an ore. Rechecking the
            // direct line to the ore here resets the route every tick when a
            // wall is between the player and the target, preventing movement.
            if (pathCooldown-- <= 0 || currentPath.isEmpty() || pathIndex >= currentPath.size()) {
                currentPath = findSafePath(client, currentTarget);
                pathIndex = 0;
                pathCooldown = 12;
            }
            if (currentPath.isEmpty()) {
                releaseMovement(client);
                client.gameMode.stopDestroyBlock();
                status = "No safe path - stopped";
                return;
            }
            BlockPos waypoint = currentPath.get(Math.min(pathIndex, currentPath.size() - 1));
            double wx = waypoint.getX() + 0.5 - client.player.getX();
            double wz = waypoint.getZ() + 0.5 - client.player.getZ();
            if (Math.sqrt(wx * wx + wz * wz) < 0.35 &&
                    Math.abs(client.player.getY() - waypoint.getY()) < 0.8) {
                pathIndex++;
                if (pathIndex >= currentPath.size()) {
                    pathCooldown = 0;
                    releaseMovement(client);
                    return;
                }
                waypoint = currentPath.get(pathIndex);
                wx = waypoint.getX() + 0.5 - client.player.getX();
                wz = waypoint.getZ() + 0.5 - client.player.getZ();
            }
            float moveYaw = (float) Math.toDegrees(Math.atan2(-wx, wz));
            client.player.setYRot(moveYaw);
            client.player.setXRot(0);
            client.options.keyUp.setDown(true);
            client.options.keyDown.setDown(false);
            client.options.keyLeft.setDown(false);
            client.options.keyRight.setDown(false);
            client.options.keyJump.setDown(waypoint.getY() > client.player.blockPosition().getY());
            status = "Following safe path to " + oreName(client.level.getBlockState(currentTarget));
        }
    }

    private static void releaseMovement(Minecraft client) {
        if (client.options == null) return;
        client.options.keyUp.setDown(false);
        client.options.keyDown.setDown(false);
        client.options.keyLeft.setDown(false);
        client.options.keyRight.setDown(false);
        client.options.keyJump.setDown(false);
    }

    private static boolean lavaNearby(Minecraft client) {
        BlockPos origin = client.player.blockPosition();
        for (int x = -2; x <= 2; x++) {
            for (int y = -1; y <= 2; y++) {
                for (int z = -2; z <= 2; z++) {
                    BlockState state = client.level.getBlockState(origin.offset(x, y, z));
                    if (state.is(Blocks.LAVA)) return true;
                }
            }
        }
        return false;
    }

    private static List<BlockPos> findSafePath(Minecraft client, BlockPos ore) {
        BlockPos start = client.player.blockPosition();
        Queue<BlockPos> queue = new ArrayDeque<>();
        Map<BlockPos, BlockPos> previous = new HashMap<>();
        Set<BlockPos> visited = new HashSet<>();
        queue.add(start);
        visited.add(start);
        BlockPos goal = null;
        int[][] directions = {{1,0},{-1,0},{0,1},{0,-1}};
        while (!queue.isEmpty() && visited.size() < 2600) {
            BlockPos here = queue.remove();
            double dx = here.getX() + 0.5 - (ore.getX() + 0.5);
            double dy = here.getY() + 1.0 - (ore.getY() + 0.5);
            double dz = here.getZ() + 0.5 - (ore.getZ() + 0.5);
            if (dx * dx + dy * dy + dz * dz <= 4.4 * 4.4) {
                goal = here;
                break;
            }
            for (int[] dir : directions) {
                for (int stepY : new int[]{0, 1, -1}) {
                    BlockPos next = here.offset(dir[0], stepY, dir[1]);
                    if (visited.contains(next) || Math.abs(next.getX() - start.getX()) > 22 ||
                            Math.abs(next.getZ() - start.getZ()) > 22 ||
                            Math.abs(next.getY() - start.getY()) > 5 || !safeStandingPosition(client, next) ||
                            !validStep(client, here, next)) {
                        continue;
                    }
                    visited.add(next);
                    previous.put(next, here);
                    queue.add(next);
                }
            }
        }
        if (goal == null) return List.of();
        List<BlockPos> reversed = new ArrayList<>();
        for (BlockPos p = goal; p != null && !p.equals(start); p = previous.get(p)) reversed.add(p);
        java.util.Collections.reverse(reversed);
        return reversed;
    }

    private static boolean validStep(Minecraft client, BlockPos from, BlockPos to) {
        int dy = to.getY() - from.getY();
        if (dy < -1 || dy > 1) return false; // Allow safe one-block steps and drops.
        if (dy == 1) {
            // A one-block rise is climbable only when the block ahead is solid
            // and the destination has enough head room.
            BlockPos stepBlock = to.below();
            BlockState stepState = client.level.getBlockState(stepBlock);
            if (stepState.getCollisionShape(client.level, stepBlock).isEmpty()) return false;
        }
        return true;
    }

    private static boolean safeStandingPosition(Minecraft client, BlockPos feet) {
        BlockState floor = client.level.getBlockState(feet.below());
        BlockState body = client.level.getBlockState(feet);
        BlockState head = client.level.getBlockState(feet.above());
        if (!floor.getFluidState().isEmpty() || floor.getCollisionShape(client.level, feet.below()).isEmpty()) return false;
        if (!body.getCollisionShape(client.level, feet).isEmpty() ||
                !head.getCollisionShape(client.level, feet.above()).isEmpty()) return false;
        return !body.is(Blocks.LAVA) && !head.is(Blocks.LAVA) && !floor.is(Blocks.LAVA);
    }

    private static boolean blockedAhead(Minecraft client) {
        var player = client.player;
        double radians = Math.toRadians(player.getYRot());
        int dx = (int) Math.round(-Math.sin(radians));
        int dz = (int) Math.round(Math.cos(radians));
        if (dx == 0 && dz == 0) return false;
        BlockPos feet = player.blockPosition().offset(dx, 0, dz);
        BlockPos head = feet.above();
        return isSolidObstacle(client, feet) || isSolidObstacle(client, head);
    }

    private static boolean isSolidObstacle(Minecraft client, BlockPos pos) {
        BlockState state = client.level.getBlockState(pos);
        return !state.isAir() && state.getFluidState().isEmpty() && !state.getCollisionShape(client.level, pos).isEmpty();
    }

    private static BlockPos findNearestOre(Minecraft client) {
        BlockPos origin = client.player.blockPosition();
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = -12; x <= 12; x++) {
            for (int y = -8; y <= 8; y++) {
                for (int z = -12; z <= 12; z++) {
                    cursor.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
                    if (!isSelectedOre(client.level.getBlockState(cursor))) continue;
                    double distance = origin.distSqr(cursor);
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = cursor.immutable();
                    }
                }
            }
        }
        return best;
    }

    private static boolean isSelectedOre(BlockState state) {
        return (ORES.getOrDefault("Coal", false) && (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE))) ||
                (ORES.getOrDefault("Iron", false) && (state.is(Blocks.IRON_ORE) || state.is(Blocks.DEEPSLATE_IRON_ORE))) ||
                (ORES.getOrDefault("Copper", false) && (state.is(Blocks.COPPER_ORE) || state.is(Blocks.DEEPSLATE_COPPER_ORE))) ||
                (ORES.getOrDefault("Gold", false) && (state.is(Blocks.GOLD_ORE) || state.is(Blocks.DEEPSLATE_GOLD_ORE) || state.is(Blocks.NETHER_GOLD_ORE))) ||
                (ORES.getOrDefault("Redstone", false) && (state.is(Blocks.REDSTONE_ORE) || state.is(Blocks.DEEPSLATE_REDSTONE_ORE))) ||
                (ORES.getOrDefault("Lapis Lazuli", false) && (state.is(Blocks.LAPIS_ORE) || state.is(Blocks.DEEPSLATE_LAPIS_ORE))) ||
                (ORES.getOrDefault("Diamond Ore (Classic)", false) && state.is(Blocks.DIAMOND_ORE)) ||
                (ORES.getOrDefault("Deepslate Diamond Ore", false) && state.is(Blocks.DEEPSLATE_DIAMOND_ORE)) ||
                (ORES.getOrDefault("Emerald", false) && (state.is(Blocks.EMERALD_ORE) || state.is(Blocks.DEEPSLATE_EMERALD_ORE)));
    }

    private static String oreName(BlockState state) {
        if (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE)) return "Coal";
        if (state.is(Blocks.IRON_ORE) || state.is(Blocks.DEEPSLATE_IRON_ORE)) return "Iron";
        if (state.is(Blocks.COPPER_ORE) || state.is(Blocks.DEEPSLATE_COPPER_ORE)) return "Copper";
        if (state.is(Blocks.GOLD_ORE) || state.is(Blocks.DEEPSLATE_GOLD_ORE) || state.is(Blocks.NETHER_GOLD_ORE)) return "Gold";
        if (state.is(Blocks.REDSTONE_ORE) || state.is(Blocks.DEEPSLATE_REDSTONE_ORE)) return "Redstone";
        if (state.is(Blocks.LAPIS_ORE) || state.is(Blocks.DEEPSLATE_LAPIS_ORE)) return "Lapis Lazuli";
        if (state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE)) return "Diamond";
        return "Emerald";
    }

    private static final class OreMinerScreen extends Screen {
        private OreMinerScreen() {
            super(Component.literal("AI Ore Miner"));
        }

        @Override
        protected void init() {
            menuOpen = true;
            int left = this.width / 2 - 100;
            int top = Math.max(12, this.height / 2 - 125);

            for (String oreName : ORES.keySet()) {
                Button oreButton = Button.builder(oreLabel(oreName), button -> {
                    ORES.put(oreName, !ORES.get(oreName));
                    button.setMessage(oreLabel(oreName));
                }).bounds(left, top, 200, 20).build();
                this.addRenderableWidget(oreButton);
                top += 22;
            }

            top += 4;
            this.addRenderableWidget(Button.builder(
                    Component.literal(miningEnabled ? "Stop" : "Start"),
                    button -> {
                        miningEnabled = !miningEnabled;
                        if (!miningEnabled) {
                            currentTarget = null;
                            currentPath = List.of();
                            releaseMovement(Minecraft.getInstance());
                            status = "Stopped";
                        } else {
                            status = "Searching for ores";
                            currentPath = List.of();
                            this.onClose();
                        }
                        button.setMessage(Component.literal(miningEnabled ? "Stop" : "Start"));
                    }
            ).bounds(left, top, 98, 22).build());

            this.addRenderableWidget(Button.builder(
                    Component.literal("Close"),
                    button -> this.onClose()
            ).bounds(left + 102, top, 98, 22).build());
        }

        @Override
        public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            int x = this.width / 2 - 125;
            int y = Math.max(8, this.height / 2 - 145);
            graphics.fill(x - 3, y - 3, x + 253, y + 252, 0xFF168BFF);
            graphics.fill(x, y, x + 250, y + 249, 0xFF111A26);
            graphics.fill(x, y, x + 250, y + 4, 0xFF39A9FF);
            graphics.centeredText(this.font, Component.literal("AI ORE MINER"), this.width / 2, y + 12, 0xFFFFFFFF);
            graphics.centeredText(this.font, Component.literal(miningEnabled ? "RUNNING" : "STOPPED"), this.width / 2, y + 28, miningEnabled ? 0xFF65E6A1 : 0xFFB5C0CC);
            graphics.centeredText(this.font, Component.literal(status.length() > 34 ? status.substring(0, 31) + "..." : status), this.width / 2, y + 42, 0xFF9FB5CB);
            super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        }

        private static Component oreLabel(String oreName) {
            return Component.literal((ORES.get(oreName) ? "[ON] " : "[OFF] ") + oreName);
        }

        @Override
        public void onClose() {
            menuOpen = false;
            super.onClose();
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }
    }
}
