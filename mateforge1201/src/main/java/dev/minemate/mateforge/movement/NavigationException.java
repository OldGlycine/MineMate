package dev.minemate.mateforge.movement;

/**
 * Typed navigation failure that preserves the legacy "path_blocked" message contract for
 * downstream callers while carrying machine-readable reason codes and budget-exhaustion status.
 */
public final class NavigationException extends IllegalStateException {
    private final String reasonCode;
    private final boolean fatalBudget;

    public NavigationException(String reasonCode, boolean fatalBudget) {
        super("path_blocked");
        this.reasonCode = reasonCode == null || reasonCode.isBlank() ? "path_blocked" : reasonCode;
        this.fatalBudget = fatalBudget;
    }

    public String reasonCode() {
        return reasonCode;
    }

    public boolean isFatalBudget() {
        return fatalBudget;
    }
}
