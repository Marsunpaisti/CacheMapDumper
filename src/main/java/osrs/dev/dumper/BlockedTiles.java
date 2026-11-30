package osrs.dev.dumper;

import osrs.dev.mapping.collisionmap.CollisionMapWriter;

/**
 * Tiles, or single sides of tiles, that are always blocked in the navigation map and the full collision export,
 * whatever the cache says.
 * For places where the cache does not match what the walker should assume, such as doors the cache
 * stores open but the game usually has closed, or gaps that an NPC always stands in.
 * The collision writer can only add blocking, so an entry here cannot open anything the cache blocks.
 */
public enum BlockedTiles
{
    // The cache stores the Varlamore thieving houses' entrance doors open, but in game they are often closed
    VARLAMORE_VICTOR_HOUSE_ENTRANCE(1636, 3103, 0, Side.NORTH),
    VARLAMORE_LAVINIA_HOUSE_ENTRANCE(1668, 3094, 0, Side.NORTH),
    VARLAMORE_CAIUS_HOUSE_ENTRANCE(1630, 3121, 0, Side.EAST),

    // Elder Guard NPCs stand in these gaps in Awowogei's palace wall, and the cache has no NPCs
    AWOWOGEI_PALACE_ELDER_GUARD_GAP(2798, 2760, 2799, 2763, 0, Side.ALL),
    // The walker passes this guard with its Talk-to transport instead
    AWOWOGEI_PALACE_SOUTH_ELDER_GUARD(2802, 2759, 0, Side.SOUTH),

    // A wrong step on the dodgy ground in Kruk's dungeon drops the player to the floor below. These seal off parts of
    // each field so that the walker crosses it only through the transport edges defined for that field
    KRUK_NORTH_DODGY_FIELD_1(2597, 9259, 2597, 9264, 1, Side.ALL),
    KRUK_NORTH_DODGY_FIELD_2(2592, 9257, 1, Side.ALL),
    KRUK_NORTH_DODGY_FIELD_3(2591, 9256, 2591, 9257, 1, Side.NORTH),
    KRUK_VINE_DODGY_FIELD(2544, 9230, 2550, 9230, 1, Side.ALL),
    KRUK_CENTRAL_DODGY_FIELD_1(2579, 9168, 2579, 9173, 1, Side.ALL),
    KRUK_CENTRAL_DODGY_FIELD_2(2582, 9168, 2582, 9173, 1, Side.ALL),
    KRUK_EAST_DODGY_FIELD_1(2631, 9168, 2637, 9168, 1, Side.ALL),
    KRUK_EAST_DODGY_FIELD_2(2628, 9156, 2628, 9161, 1, Side.ALL),
    KRUK_EAST_DODGY_FIELD_3(2629, 9161, 2629, 9166, 1, Side.ALL),
    KRUK_EAST_DODGY_FIELD_4(2630, 9169, 2630, 9172, 1, Side.ALL),
    KRUK_EAST_DODGY_FIELD_5(2630, 9166, 2632, 9166, 1, Side.ALL),
    KRUK_EAST_DODGY_FIELD_6(2632, 9167, 2632, 9168, 1, Side.ALL),
    KRUK_EAST_DODGY_FIELD_7(2631, 9169, 1, Side.ALL),
    // The field's north row stays reachable from the south only
    KRUK_EAST_DODGY_FIELD_NORTH_ROW_1(2632, 9176, 2639, 9176, 1, Side.NORTH),
    KRUK_EAST_DODGY_FIELD_NORTH_ROW_2(2632, 9176, 2639, 9176, 1, Side.EAST),
    KRUK_WEST_DODGY_FIELD(2510, 9145, 2514, 9147, 1, Side.ALL),
    ;

    public enum Side
    {
        NORTH, EAST, SOUTH, WEST,
        /** The whole tile: it cannot be entered or left in any direction */
        ALL
    }

    private final int minX;
    private final int minY;
    private final int maxX;
    private final int maxY;
    private final int plane;
    private final Side side;

    BlockedTiles(int x, int y, int plane, Side side)
    {
        this(x, y, x, y, plane, side);
    }

    /**
     * Blocks the same side of every tile in the rectangle between the two corners, inclusive.
     */
    BlockedTiles(int x1, int y1, int x2, int y2, int plane, Side side)
    {
        this.minX = Math.min(x1, x2);
        this.minY = Math.min(y1, y2);
        this.maxX = Math.max(x1, x2);
        this.maxY = Math.max(y1, y2);
        this.plane = plane;
        this.side = side;
    }

    public static void applyAll(CollisionMapWriter writer)
    {
        forEachTile((x, y, plane, side) -> apply(writer, x, y, plane, side));
    }

    public static void applyAll(FullCollisionMap map)
    {
        forEachTile(map::blockMovement);
    }

    private static void forEachTile(TileSideAction action)
    {
        for (BlockedTiles blocked : values())
        {
            for (int x = blocked.minX; x <= blocked.maxX; x++)
            {
                for (int y = blocked.minY; y <= blocked.maxY; y++)
                {
                    action.apply(x, y, blocked.plane, blocked.side);
                }
            }
        }
    }

    private static void apply(CollisionMapWriter writer, int x, int y, int plane, Side side)
    {
        switch (side)
        {
            case NORTH:
                writer.northBlocking(x, y, plane, true);
                break;
            case EAST:
                writer.eastBlocking(x, y, plane, true);
                break;
            case SOUTH:
                writer.southBlocking(x, y, plane, true);
                break;
            case WEST:
                writer.westBlocking(x, y, plane, true);
                break;
            case ALL:
                writer.fullBlocking(x, y, plane, true);
                break;
        }
    }

    @FunctionalInterface
    private interface TileSideAction
    {
        void apply(int x, int y, int plane, Side side);
    }
}
