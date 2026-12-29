package barfsuite.agent;

import barfsuite.ui.Lang;

/** Session permission modes. */
public enum SessionMode {
    /** Every needsApproval tool asks. */
    SEGURO,
    /** Read-only non-high-risk tools run automatically; replay/destructive still ask. */
    OPERACIONAL,
    /** Nothing asks - the risk was confirmed once in the UI (YoloDialog equivalent). */
    TOTAL;

    /** The mode's wording in the chosen language. */
    public String label() {
        return switch (this) {
            case SEGURO      -> Lang.t("Safe", "Seguro");
            case OPERACIONAL -> Lang.t("Operational", "Operacional");
            case TOTAL       -> Lang.t("Full Access - #Pwn3dAll", "Acesso Total - #OwnaEles");
        };
    }

    /** The auto-allow rule of the execution pipeline. */
    public boolean autoAllow(AgentToolModel.ToolSpec spec) {
        return switch (this) {
            case TOTAL -> true;
            case OPERACIONAL -> spec.readOnly() && spec.riskLevel() != AgentToolModel.RiskLevel.HIGH;
            case SEGURO -> false;
        };
    }
}
