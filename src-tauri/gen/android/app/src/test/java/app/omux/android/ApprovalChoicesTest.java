package app.omux.android;

import org.junit.Test;
import static org.junit.Assert.*;
import static app.omux.android.ApprovalChoices.Choice.*;

public class ApprovalChoicesTest {
    private static final String START = "Would you like to run the following command?\n  $ gradlew\n";
    private static final String THREE = START + "› 1. Yes, proceed (y)\n"
            + "  2. Yes, and don't ask again for commands that\n     start with gradlew (p)\n"
            + "  3. No, and tell Codex what to do differently (esc)\n";

    @Test public void cyclesThroughAllThreeWithDesktopOnlyMiddleOption() {
        var menu = ApprovalChoices.parse(THREE);
        assertEquals(ALLOW, menu.current());
        menu.move(1);
        assertEquals(DESKTOP, menu.current());
        menu.move(1);
        assertEquals(DENY, menu.current());
        menu.move(1);
        assertEquals(ALLOW, menu.current());
        menu.move(-1);
        assertEquals(DENY, menu.current());
    }

    @Test public void followsInitialHighlightAndDoesNotReuseOldChoices() {
        var menu = ApprovalChoices.parse(THREE + START + "  1. Yes, proceed (y)\n> 2. No, continue without running it (n)");
        assertEquals(DENY, menu.current());
        menu.move(-1);
        assertEquals(ALLOW, menu.current());
        assertEquals(DESKTOP, ApprovalChoices.parse(THREE.replace("› 1.", "  1.").replace("  2.", "› 2.")).current());
    }

    @Test public void incompleteAndUnknownPromptsKeepStandardReview() {
        assertNull(ApprovalChoices.parse(THREE + START));
        assertNull(ApprovalChoices.parse("1. Yes, proceed (y)\n2. No, continue without running it (n)"));
        assertNull(ApprovalChoices.parse(THREE.replace("don't ask again", "other option")));
    }
}
