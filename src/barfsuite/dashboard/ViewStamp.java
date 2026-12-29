package barfsuite.dashboard;

/**
 * Whether a view that walks thousands of rows to redraw has anything new.
 *
 * <p>The dashboard's site tree and sites table are fed by the scan log, the
 * findings and the task's site list. Each keeps one of these and hands it the
 * figures its view reads; when nothing has moved since the last draw, the
 * tick skips the walk.
 */
final class ViewStamp {

    private Object task;
    private long traffic = -1;
    private long findings = -1;
    private long sites = -1;

    /**
     * True when any of the inputs moved since the last call, which then
     * remembers them. {@code traffic} is the scan log's row-set stamp,
     * {@code findings} the issue-list stamp (a view that never reads the
     * findings passes 0 every time) and {@code sites} the task's site
     * progress version. A different task always moves, and so does a cleared
     * view: pass null and -1 for it.
     */
    boolean moved(Object task, long traffic, long findings, long sites) {
        if (this.task == task && this.traffic == traffic && this.findings == findings
                && this.sites == sites) return false;
        this.task = task;
        this.traffic = traffic;
        this.findings = findings;
        this.sites = sites;
        return true;
    }
}
