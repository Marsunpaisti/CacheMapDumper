package osrs.dev.dumper;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessingUtilsTest {
    // The game blocked tiles with settings 9, 11 and 17 in the Hunters' Guild basement and at Wintertodt,
    // so drawing bits combined with the blocked bit must still block
    @ParameterizedTest
    @ValueSource(ints = {1, 3, 5, 7, 9, 11, 13, 17, 19, 25})
    void settingsWithTheBlockedBitBlockTheFloor(int settings) {
        assertTrue(ProcessingUtils.isBlockingFloorType(settings));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 4, 8, 10, 16, 24})
    void settingsWithoutTheBlockedBitLeaveTheFloorWalkable(int settings) {
        assertFalse(ProcessingUtils.isBlockingFloorType(settings));
    }
}
