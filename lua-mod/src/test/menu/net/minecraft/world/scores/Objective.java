package net.minecraft.world.scores;

import net.minecraft.network.chat.Component;

public record Objective(Scoreboard board, String name, Component displayName) {
    public Objective(Scoreboard board) { this(board, "server", null); }
    public Scoreboard getScoreboard() { return board; }
    public String getName() { return name; }
    public Component getDisplayName() { return displayName; }
}
