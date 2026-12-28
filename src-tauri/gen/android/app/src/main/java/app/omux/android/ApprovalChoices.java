package app.omux.android;

// Navigation is local. Only a reviewed, one-time decision goes to the host.
final class ApprovalChoices {
    enum Choice {
        ALLOW("Allow once"), DESKTOP("Always allow · On computer only"), DENY("Disallow");
        final String label;
        Choice(String label) { this.label = label; }
    }

    private final Choice[] choices;
    private int index;

    private ApprovalChoices(boolean persistent, int selected) {
        choices = persistent ? Choice.values() : new Choice[]{Choice.ALLOW, Choice.DENY};
        index = selected;
    }

    static ApprovalChoices parse(String text) {
        int heading = text.lastIndexOf("Would you like to run the following command?");
        if (heading < 0) return null;
        boolean started = false, persistent = false;
        int selected = 0;
        for (String line : text.substring(heading).split("\n")) {
            String row = line.strip();
            boolean highlighted = row.startsWith("›") || row.startsWith(">");
            if (highlighted) row = row.substring(1).strip();
            if (row.equals("1. Yes, proceed (y)")) {
                started = true;
                persistent = false;
                selected = 0;
            } else if (started && row.startsWith("2. Yes, and don't ask again")) {
                persistent = true;
                if (highlighted) selected = 1;
            } else if (started && row.startsWith(persistent ? "3. No, " : "2. No, ")
                    && (row.endsWith("(esc)") || row.endsWith("(n)"))) {
                return new ApprovalChoices(persistent, highlighted ? (persistent ? 2 : 1) : selected);
            }
        }
        return null;
    }

    Choice current() { return choices[index]; }
    void move(int direction) { index = Math.floorMod(index + direction, choices.length); }
    String label() { return "Phone choice " + (index + 1) + " of " + choices.length + " · " + current().label; }
}
