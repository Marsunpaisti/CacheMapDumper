package osrs.dev.dumper;

import osrs.dev.mapping.collisionmap.CollisionMapWriter;

/**
 * Tile sides that are always blocked in the collision map, whatever the cache says.
 * For places where the cache does not match what the walker should assume, such as doors
 * the cache stores open but the game usually has closed.
 * The collision writer can only add blocking, so an entry here cannot open a side the cache blocks.
 */
public enum BlockedTileSide
{
    // The cache stores the Varlamore thieving houses' entrance doors open, but in game they are often closed
    VARLAMORE_VICTOR_HOUSE_ENTRANCE(1636, 3103, 0, Side.NORTH),
    VARLAMORE_LAVINIA_HOUSE_ENTRANCE(1668, 3094, 0, Side.NORTH),
    VARLAMORE_CAIUS_HOUSE_ENTRANCE(1630, 3121, 0, Side.EAST),
    ;

    public enum Side
    {
        NORTH, EAST, SOUTH, WEST
    }

    private final int x;
    private final int y;
    private final int plane;
    private final Side side;

    BlockedTileSide(int x, int y, int plane, Side side)
    {
        this.x = x;
        this.y = y;
        this.plane = plane;
        this.side = side;
    }

    public static void applyAll(CollisionMapWriter writer)
    {
        for (BlockedTileSide blocked : values())
        {
            switch (blocked.side)
            {
                case NORTH:
                    writer.northBlocking(blocked.x, blocked.y, blocked.plane, true);
                    break;
                case EAST:
                    writer.eastBlocking(blocked.x, blocked.y, blocked.plane, true);
                    break;
                case SOUTH:
                    writer.southBlocking(blocked.x, blocked.y, blocked.plane, true);
                    break;
                case WEST:
                    writer.westBlocking(blocked.x, blocked.y, blocked.plane, true);
                    break;
            }
        }
    }
}
