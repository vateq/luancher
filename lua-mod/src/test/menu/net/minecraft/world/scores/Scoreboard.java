package net.minecraft.world.scores;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.NumberFormat;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

public class Scoreboard {
    private final java.util.Map<String, Objective> entries = new java.util.HashMap<>();
    private final java.util.Map<DisplaySlot, Objective> slots = new java.util.EnumMap<>(DisplaySlot.class);
    public final java.util.List<Integer> scores = new java.util.ArrayList<>();
    private final java.util.Map<Objective, java.util.Map<String, ScoreAccess>> values = new java.util.IdentityHashMap<>();
    public ScoreAccess getOrCreatePlayerScore(ScoreHolder owner, Objective objective, boolean force) {
        return values.computeIfAbsent(objective, k -> new java.util.HashMap<>())
            .computeIfAbsent(owner.getScoreboardName(), k -> new ScoreAccess() {
            private int value;
            private boolean locked = true;
            private Component name;
            public int get() { return value; }
            public void set(int score) { value = score; scores.add(score); }
            public boolean locked() { return locked; }
            public void unlock() { locked = false; }
            public void lock() { locked = true; }
            public Component display() { return name; }
            public void display(Component value) { name = value; }
            public void numberFormatOverride(NumberFormat format) {}
        });
    }
    public Objective getDisplayObjective(DisplaySlot slot) { return slots.get(slot); }
    public void setDisplayObjective(DisplaySlot slot, Objective objective) { slots.put(slot, objective); }
    public Objective getObjective(String key) { return entries.get(key); }
    public Objective addObjective(String key, ObjectiveCriteria criteria, Component name,
                                  ObjectiveCriteria.RenderType type, boolean auto, NumberFormat format) {
        if (entries.containsKey(key)) throw new IllegalArgumentException("Duplicate objective " + key);
        Objective objective = new Objective(this, key, name);
        entries.put(key, objective);
        return objective;
    }
    public void removeObjective(Objective objective) {
        slots.values().removeIf(value -> value == objective);
        values.remove(objective);
        entries.remove(objective.getName());
    }
}
