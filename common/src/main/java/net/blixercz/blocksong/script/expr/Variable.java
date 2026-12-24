package net.blixercz.blocksong.script.expr;

import java.util.Locale;

/** The variables scripts can read. Values come from an {@link Environment}. */
public enum Variable {
    X(Type.NUMBER, "player X coordinate"),
    Y(Type.NUMBER, "player Y coordinate (height)"),
    Z(Type.NUMBER, "player Z coordinate"),
    TIME(Type.NUMBER, "time of day in ticks, 0-23999 (0 = sunrise, 6000 = noon, 18000 = midnight)"),
    IS_DAY(Type.BOOLEAN, "the sky is bright (false in dimensions without a day cycle)"),
    IS_NIGHT(Type.BOOLEAN, "the sky is dark (false in dimensions without a day cycle)"),
    RAINING(Type.BOOLEAN, "it is raining or snowing in the dimension"),
    THUNDERING(Type.BOOLEAN, "there is a thunderstorm in the dimension"),
    RAIN_HERE(Type.BOOLEAN, "rain falls at the player's position"),
    SNOW_HERE(Type.BOOLEAN, "snow falls at the player's position"),
    SKY_VISIBLE(Type.BOOLEAN, "the player can see the sky (nothing solid above)"),
    SKY_LIGHT(Type.NUMBER, "sky light level at the player's head, 0-15"),
    BLOCK_LIGHT(Type.NUMBER, "block light level at the player's head, 0-15"),
    UNDERWATER(Type.BOOLEAN, "the player's head is in water"),
    IN_LAVA(Type.BOOLEAN, "the player is in lava"),
    DIMENSION(Type.STRING, "dimension id, e.g. 'minecraft:the_nether'", true),
    BIOME(Type.STRING, "biome id at the player's position, e.g. 'minecraft:plains'", true),
    BOSS_ACTIVE(Type.BOOLEAN, "a boss bar is shown"),
    BOSS_MUSIC(Type.BOOLEAN, "a shown boss bar asks for boss music (e.g. the Ender Dragon)"),
    STRUCTURES_KNOWN(Type.BOOLEAN, "structure information is available: in singleplayer, and on servers with BlockSong");

    private final Type type;
    private final String description;
    private final boolean id;

    Variable(Type type, String description) {
        this(type, description, false);
    }

    Variable(Type type, String description, boolean id) {
        this.type = type;
        this.description = description;
        this.id = id;
    }

    public Type type() {
        return type;
    }

    public String description() {
        return description;
    }

    /** True for string variables holding a resource id, so {@code biome == 'plains'} works. */
    public boolean isId() {
        return id;
    }

    /** Rough price of reading it, compared to a simple one (1); decides the order of tests in a condition. */
    int cost() {
        return switch (this) {
            case BIOME, RAIN_HERE, SNOW_HERE -> 4;
            case SKY_VISIBLE, SKY_LIGHT, BLOCK_LIGHT, DIMENSION -> 2;
            default -> 1;
        };
    }

    /** The name used in scripts, e.g. {@code is_day}. */
    public String scriptName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
