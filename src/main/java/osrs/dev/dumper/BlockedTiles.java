package osrs.dev.dumper;

import osrs.dev.mapping.collisionmap.CollisionMapWriter;

/**
 * Tiles, or single sides of tiles, that are always blocked in the collision map, whatever the cache says.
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
        for (BlockedTiles blocked : values())
        {
            for (int x = blocked.minX; x <= blocked.maxX; x++)
            {
                for (int y = blocked.minY; y <= blocked.maxY; y++)
                {
                    blocked.apply(writer, x, y);
                }
            }
        }
    }

    private void apply(CollisionMapWriter writer, int x, int y)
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
}
