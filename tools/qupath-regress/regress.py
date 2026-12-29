#!/usr/bin/env python3
"""End-to-end regression checks for Fiber Tracing, run inside a real QuPath through qupath-mcp.

The Python harness proves the fiber server; this proves the QuPath side: the dialog, the batch
dialog, the headless API, run logs and the objects that end up in the hierarchy. Each scenario
drives QuPath the way a person would (open the dialog, set controls by their labels, press the
button) and then reads the result back with Groovy as a fingerprint: object count, classes, and
sums of the measurements and ROI lengths.

    python3 regress.py                 # run everything, compare with expected.json
    python3 regress.py --record        # run everything, (re)write expected.json
    python3 regress.py flow_parallel   # run selected scenarios

Some scenarios compare two runs with each other (serial vs parallel tiles, dialog vs headless API)
and pass or fail on their own. The rest compare against the recorded fingerprints, so a change in
detection output shows up as a failure that names the scenario and the field that moved. Record
again after an intended change.

Needs: a QuPath 0.7 with this extension and the qupath-mcp extension installed, its MCP server on
MCP_PORT (default 51516, the Linux QuPath), and the fiber server on 5101. Paths come from the
environment (see CONFIG below).
"""
import argparse
import glob
import json
import os
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
CONFIG = {
    "port": os.environ.get("MCP_PORT", "51516"),
    "image": os.environ.get("REGRESS_IMAGE",
                            "/mnt/h/hclaude/JOVE/liver_L002_1_20x_42841_11994_7.0_biref_003.ome.tif"),
    "workdir": os.environ.get("REGRESS_DIR", os.path.expanduser("~/fiber-tracing-regress")),
    "qupath_log": os.environ.get("REGRESS_QUPATH_LOG",
                                 os.path.expanduser("~/fiber-tracing-regress/qupath.out")),
    "expected": os.path.join(HERE, "expected.json"),
}
DIALOG = "Fiber Tracing - Trace Fibers"
BATCH = "Run across project"


# ---- MCP client -----------------------------------------------------------------------------

class Mcp:
    """Minimal streamable-HTTP JSON-RPC client for the qupath-mcp server."""

    def __init__(self, port):
        self.url = f"http://127.0.0.1:{port}/mcp"
        self.session = None
        self.n = 0

    def _post(self, body):
        if "method" in body and not body["method"].startswith("notifications/"):
            self.n += 1
            body = dict(body, id=self.n)
        body["jsonrpc"] = "2.0"
        req = urllib.request.Request(self.url, data=json.dumps(body).encode(), method="POST",
                                     headers={"Content-Type": "application/json",
                                              "Accept": "application/json, text/event-stream"})
        if self.session:
            req.add_header("Mcp-Session-Id", self.session)
        with urllib.request.urlopen(req, timeout=3600) as r:
            self.session = r.headers.get("Mcp-Session-Id") or self.session
            raw, ctype = r.read().decode(), r.headers.get("Content-Type", "")
        if not raw.strip():
            return None
        if "text/event-stream" in ctype:
            msgs = [json.loads(l[5:]) for l in raw.splitlines() if l.startswith("data:")]
            return next((m for m in msgs if "result" in m or "error" in m), msgs[-1])
        return json.loads(raw)

    def connect(self):
        self._post({"method": "initialize", "params": {
            "protocolVersion": "2025-06-18", "capabilities": {},
            "clientInfo": {"name": "fiber-tracing-regress", "title": "Fiber Tracing regression", "version": "1"}}})
        self._post({"method": "notifications/initialized"})
        # Newer qupath-mcp builds (0.1.5-log.4+) ask each client to name itself and append a
        # reminder to every reply until it does; older builds have no qupath_hello.
        try:
            self.call("qupath_hello", agent=os.environ.get("MCP_AGENT", "FIBER_TRACING"),
                      purpose=os.environ.get("MCP_PURPOSE", "Fiber Tracing regression / runs"))
        except RuntimeError:
            pass

    def call(self, tool, **args):
        r = self._post({"method": "tools/call", "params": {"name": tool, "arguments": args}})
        if "error" in r:
            raise RuntimeError(f"{tool}: {r['error']}")
        res = r["result"]
        text = "\n".join(c.get("text", "") for c in res.get("content", []) if c.get("type") == "text")
        text = "\n".join(l for l in text.split("\n") if not l.startswith("Name this chat with qupath_hello"))
        if res.get("isError"):
            raise RuntimeError(f"{tool}{args}: {text}")
        return text

    def groovy(self, code, timeout_s=3000):
        out = self.call("qupath_run_groovy", code=code, timeout_s=timeout_s)
        # "output:\n...\n\nresult: X" -> X, with printed lines available too
        return out.rsplit("result: ", 1)[-1].strip(), out


# ---- QuPath helpers -------------------------------------------------------------------------

def log_mark():
    try:
        with open(CONFIG["qupath_log"], errors="replace") as f:
            return sum(1 for _ in f)
    except FileNotFoundError:
        return 0


def wait_log(mark, needle, timeout=1800, also_fail=("Exception in thread",)):
    """Wait for `needle` in QuPath's log after line `mark`; return the new lines."""
    t0 = time.monotonic()
    while time.monotonic() - t0 < timeout:
        with open(CONFIG["qupath_log"], errors="replace") as f:
            lines = f.readlines()[mark:]
        if any(needle in l for l in lines):
            return lines
        bad = [l.strip() for l in lines if any(s in l for s in also_fail)]
        if bad:
            raise RuntimeError(f"QuPath logged {bad[0]!r} while waiting for '{needle}'")
        time.sleep(2)
    raise TimeoutError(f"'{needle}' not in QuPath's log after {timeout}s")


FINGERPRINT = r'''
def h = qupath.getImageData().getHierarchy()
def objs = (h.getDetectionObjects() + h.getAnnotationObjects()).findAll {
    def c = it.getPathClass()?.toString(); c == "Fiber" || c?.startsWith("TACS") }
def keys = ["Length (um)", "Angle (deg)", "Width mean (um)", "Width median (um)", "Straightness",
            "Curvature (deg/um)"]
def sums = keys.collectEntries { k -> [k, objs.sum { o -> def v = o.getMeasurementList().get(k);
            (v == null || Double.isNaN(v)) ? 0d : v } ?: 0d] }
def out = [n: objs.size(),
           classes: objs.countBy { it.getPathClass().toString() }.sort(),
           roi_length: objs.sum { it.getROI().getLength() } ?: 0d,
           run_ids: objs.collect { it.getMeasurementList().get("Run ID") }.unique().size(),
           sums: sums]
return groovy.json.JsonOutput.toJson(out)
'''


def fingerprint(q):
    fp = json.loads(q.groovy(FINGERPRINT)[0])
    fp["roi_length"] = round(fp["roi_length"], 2)
    fp["sums"] = {k: round(v, 2) for k, v in fp["sums"].items()}
    return fp


def open_image(q, path=None):
    q.groovy('qupath.getImageData()?.setChanged(false)\nreturn "ok"')
    q.call("qupath_open", path_or_uri=path or CONFIG["image"])
    q.call("qupath_wait", text=os.path.basename(path or CONFIG["image"]), timeout_s=60)


def reset_hierarchy(q, rects=(), named=None, shapes=()):
    """Clear the image and add rectangle (x, y, w, h) and ellipse annotations; select the first."""
    code = '''
import qupath.lib.objects.PathObjects
import qupath.lib.roi.ROIs
import qupath.lib.regions.ImagePlane
def h = qupath.getImageData().getHierarchy()
def p = ImagePlane.getDefaultPlane()
def made = []
''' + "".join(
        f'made << PathObjects.createAnnotationObject(ROIs.createRectangleROI({x},{y},{w},{h_}, p))\n'
        for x, y, w, h_ in rects) + "".join(
        f'made << PathObjects.createAnnotationObject(ROIs.createEllipseROI({x},{y},{w},{h_}, p))\n'
        for x, y, w, h_ in shapes) + f'''
{"".join(f'made[{i}].setName("{n}"){chr(10)}' for i, n in enumerate(named or []))}
fx {{ h.clearAll(); h.addObjects(made); if (made) h.getSelectionModel().setSelectedObject(made[0]) }}
return made.size()
'''
    return q.groovy(code)[0]


def select_named(q, name):
    q.groovy(f'''def h = qupath.getImageData().getHierarchy()
def a = h.getAnnotationObjects().find {{ it.getName() == "{name}" }}
fx {{ h.getSelectionModel().setSelectedObject(a) }}
return a != null''')


def remove_fibres(q):
    q.groovy('''def h = qupath.getImageData().getHierarchy()
def f = (h.getDetectionObjects() + h.getAnnotationObjects()).findAll {
    def c = it.getPathClass()?.toString(); c == "Fiber" || c?.startsWith("TACS") }
fx { h.removeObjects(f, true) }
return f.size()''')


def close_dialogs(q):
    for title in (BATCH, DIALOG):
        try:
            q.call("qupath_close", window=title)
        except RuntimeError:
            pass


def open_dialog(q):
    close_dialogs(q)
    q.call("qupath_menu", path="Extensions>Fiber Tracing>Trace Fibers...")
    q.call("qupath_wait", text="Apply to chosen area", window=DIALOG, timeout_s=60)
    q.groovy(f'''def w = window("{DIALOG}")
fx {{ w.scene.root.lookupAll(".titled-pane").each {{ it.setExpanded(true) }} }}
// The dialog remembers exclusion regions between runs; no scenario uses them, so start without.
def ex = fx {{ w.scene.root.lookupAll("*").find {{ it.getClass().getSimpleName() == "ExclusionSection" }} }}
if (ex != null) fx {{ ex.enableCheck.setSelected(false) }}
return "ok"''')


def set_controls(q, settings):
    """settings: list of (kind, control-label, value); kind is 'set' or 'select'."""
    for kind, control, value in settings:
        if kind == "set":
            q.call("qupath_set", value=value, control=control, window=DIALOG)
        else:
            q.call("qupath_select", text=value, control=control, window=DIALOG)


def apply_dialog(q, timeout=1800):
    mark = log_mark()
    q.call("qupath_click", text="Apply to chosen area", window=DIALOG)
    lines = wait_log(mark, "committing", timeout)
    for l in lines:
        if "Post-process:" in l or "Tracing" in l:
            print("     " + l.split(" - ", 1)[-1].strip())
    time.sleep(2)  # objects are added on the FX thread after the log line
    return lines


# Every scenario starts from these, because the dialog persists its settings: without them a
# scenario inherits whatever the previous one left (a recorded baseline once ran entirely at the
# large scenario's threshold of 3500). Threshold 6682 is this image's default.
BASE = [("set", "Downsample", 1),
        ("set", "Background threshold", 6682), ("set", "Min fiber length (um)", 15),
        ("set", "Two-pass (second threshold)", "false"),
        ("set", "Use whole image (ignore selection)", "false"),
        ("set", "Restrict to selected object (mask + clip)", "false"),
        ("set", "Classify TACS relative to a boundary", "false"),
        ("set", "Create detections (not annotations)", "true"),
        ("set", "Remove existing Fiber/TACS objects in the region first", "true"),
        # Also remembered: left on, it adds a score to every fiber.
        ("set", "Anti-flow check (adds a per-fiber score)", "false")]
# The dialog shows a tracer's own settings only while that tracer is chosen, so they follow it here.
FIRE = [("select", "Tracer", "FIRE (seed & extend)"), ("select", "Detection preset", "Custom"),
        ("set", "Smoothing (sigma, px)", 0), ("set", "Seed spacing (um, lower = denser seeding)", 16)]
FLOW = [("select", "Tracer", "Flow (orientation field)"), ("set", "Parallel tiles", 1)]
CENTERLINE = [("select", "Tracer", "Centerline (medial axis)"), ("set", "Parallel tiles", 1)]


# ---- scenarios ------------------------------------------------------------------------------
# Each returns (fingerprint-or-None, list of failure messages). A fingerprint is compared with
# expected.json; the messages are checks the scenario makes on its own.

def s_flow_parallel(q):
    """Flow tracer, 2400 px region: 4 parallel tiles must give exactly the serial result."""
    reset_hierarchy(q, rects=[(4000, 2500, 2400, 2400)])
    open_dialog(q)
    set_controls(q, BASE + FLOW)
    apply_dialog(q)
    serial = fingerprint(q)
    set_controls(q, [("set", "Parallel tiles", 4)])
    apply_dialog(q)
    par = fingerprint(q)
    fails = [] if strip_ids(serial) == strip_ids(par) else [f"parallel differs: {diff(serial, par)}"]
    return serial, fails


def s_centerline_parallel(q):
    """Centerline uses the same worker pool as Flow; parallel must equal serial."""
    reset_hierarchy(q, rects=[(4000, 2500, 2400, 2400)])
    open_dialog(q)
    set_controls(q, BASE + CENTERLINE)
    apply_dialog(q)
    serial = fingerprint(q)
    set_controls(q, [("set", "Parallel tiles", 4)])
    apply_dialog(q)
    par = fingerprint(q)
    fails = [] if strip_ids(serial) == strip_ids(par) else [f"parallel differs: {diff(serial, par)}"]
    return serial, fails


def s_fire_parallel_requested(q):
    """FIRE ignores Parallel tiles on the server; asking for 4 must neither time out nor change it."""
    reset_hierarchy(q, rects=[(4000, 2500, 1600, 1600)])
    open_dialog(q)
    set_controls(q, BASE + FIRE)
    apply_dialog(q)
    serial = fingerprint(q)
    set_controls(q, FLOW + [("set", "Parallel tiles", 4)] + FIRE)
    lines = apply_dialog(q)
    par = fingerprint(q)
    fails = []
    if strip_ids(serial) != strip_ids(par):
        fails.append(f"parallel request changed FIRE output: {diff(serial, par)}")
    skipped = [l for l in lines if "skipped" in l or "timed out" in l.lower()]
    if skipped:
        fails.append(f"{len(skipped)} tile(s) skipped/timed out with parallel requested")
    return serial, fails


def s_fire_smoothing(q):
    """FIRE at Smoothing 1 on unmodified CT-FIRE: the server's threshold compensation keeps fibers."""
    # CT-FIRE's smooth() scales a 2D image by the kernel's center weight (0.40 at sigma 1), so
    # without the compensation in fiber_socket_server._fire_params_for_smoothing almost nothing
    # passes the threshold and the count collapses.
    reset_hierarchy(q, rects=[(4000, 2500, 1600, 1600)])
    open_dialog(q)
    set_controls(q, BASE + FIRE)
    apply_dialog(q)
    n0 = fingerprint(q)["n"]
    set_controls(q, [("set", "Smoothing (sigma, px)", 1)])
    apply_dialog(q)
    fp = fingerprint(q)
    set_controls(q, [("set", "Smoothing (sigma, px)", 0)])
    fails = []
    if fp["n"] < 0.5 * n0:
        fails.append(f"Smoothing 1 gave {fp['n']} fibers against {n0} at Smoothing 0 (needs at least half)")
    return fp, fails


def s_headless_vs_dialog(q):
    """FiberTracing.detectFibers on an annotation vs the dialog on the same region, FIRE defaults."""
    reset_hierarchy(q, rects=[(4000, 2500, 1600, 1600)], named=["region"])
    # Open at downsample 2 and switch to 1 in the open dialog: the dialog used to keep the stats of
    # the downsample it opened at, so this is the path that diverged from the headless API.
    open_dialog(q)
    set_controls(q, [("set", "Downsample", 2)])
    close_dialogs(q)
    open_dialog(q)
    set_controls(q, BASE + FIRE)
    apply_dialog(q)   # also persists the tuned settings the headless API reads
    dialog = fingerprint(q)
    close_dialogs(q)
    remove_fibres(q)
    n, _ = q.groovy('''import qupath.ext.fibertracing.FiberTracing
return FiberTracing.detectFibersInAnnotations(qupath.getImageData())''')
    time.sleep(1)
    headless = fingerprint(q)
    fails = []
    if strip_ids(dialog) != strip_ids(headless):
        fails.append(f"headless != dialog: {diff(dialog, headless)}")
    return {"dialog": dialog, "headless": headless}, fails


ELLIPSE = (4200, 2700, 2000, 1600)


def s_restrict_to_object(q):
    """Restrict-to-object on an ellipse: fibers well inside must come out unchanged."""
    reset_hierarchy(q, shapes=[ELLIPSE])
    open_dialog(q)
    set_controls(q, BASE + FLOW)
    apply_dialog(q)
    free = json.loads(q.groovy(ANGLES)[0])
    set_controls(q, [("set", "Restrict to selected object (mask + clip)", "true")])
    apply_dialog(q)
    fp = fingerprint(q)
    clipped = json.loads(q.groovy(ANGLES)[0])
    set_controls(q, [("set", "Restrict to selected object (mask + clip)", "false")])
    import math
    x, y, w, h = ELLIPSE
    cx, cy, ax, ay = x + w / 2, y + h / 2, w / 2, h / 2

    def r(px, py):  # 1.0 on the ellipse
        return math.sqrt(((px - cx) / ax) ** 2 + ((py - cy) / ay) ** 2)
    # A fibre with both ends well inside (r < 0.85, >= ~120 px from the edge) is not clipped, and the
    # mask is too far away to change its trace, so it must reappear with the same angle.
    inner = [f for f in free if r(f[3], f[4]) < 0.85 and r(f[5], f[6]) < 0.85]
    worst, missing = 0.0, 0
    for f in inner:
        c = min(clipped, key=lambda g: (g[0] - f[0]) ** 2 + (g[1] - f[1]) ** 2, default=None)
        if c is None or math.hypot(c[0] - f[0], c[1] - f[1]) > 2.0:
            missing += 1
            continue
        d = abs(c[2] - f[2]) % 180
        worst = max(worst, min(d, 180 - d))
    fails = []
    if len(inner) < 5:
        fails.append(f"only {len(inner)} fibers well inside the ellipse; nothing to compare")
    if missing:
        fails.append(f"{missing}/{len(inner)} fibers well inside the ellipse vanished under restrict-to-object")
    if worst > 1.0:
        fails.append(f"angle of a fiber well inside moved by {worst:.1f} deg under restrict-to-object")
    fp["restrict_inner"] = len(inner)
    return fp, fails


ANGLES = r'''
def h = qupath.getImageData().getHierarchy()
def f = h.getDetectionObjects().findAll { it.getPathClass()?.toString() == "Fiber" }
return groovy.json.JsonOutput.toJson(f.collect { def r = it.getROI(); def p = r.getAllPoints()
    [r.getCentroidX(), r.getCentroidY(), it.getMeasurementList().get("Angle (deg)"), p[0].x, p[0].y, p[-1].x, p[-1].y] })
'''


def s_tacs(q):
    """TACS against an ellipse boundary inside a larger region: classes must be assigned and stable."""
    reset_hierarchy(q, rects=[(3600, 2200, 3000, 3000)], shapes=[(4400, 3000, 1400, 1400)],
                    named=["region", "tumour"])
    select_named(q, "region")
    open_dialog(q)
    set_controls(q, BASE + FLOW + [("set", "Classify TACS relative to a boundary", "true"),
                                   ("select", "Boundary annotation", "tumour")])
    apply_dialog(q)
    fp = fingerprint(q)
    set_controls(q, [("set", "Classify TACS relative to a boundary", "false")])
    fails = []
    tacs = {k: v for k, v in fp["classes"].items() if k.startswith("TACS")}
    if len(tacs) < 2:
        fails.append(f"expected several TACS classes, got {fp['classes']}")
    return fp, fails


def s_batch_two_images(q):
    """Batch over two project images (inside annotations): both get fibers, one fixed intensity range."""
    proj = os.path.join(CONFIG["workdir"], "proj2")
    q.groovy(f'''import qupath.lib.projects.Projects
import qupath.lib.images.servers.ImageServers
import qupath.lib.objects.PathObjects
import qupath.lib.roi.ROIs
import qupath.lib.regions.ImagePlane
def dir = new File("{proj}")
if (dir.exists()) dir.deleteDir()
dir.mkdirs()
def project = Projects.createProject(dir, java.awt.image.BufferedImage)
def uri = new File("{CONFIG['image']}").toURI()
[["a", 4000, 2500], ["b", 1500, 3800]].each {{ n, x, y ->
    def e = project.addImage(ImageServers.buildServer(uri).getBuilder())
    e.setImageName("liver_" + n)
    def d = e.readImageData()
    d.getHierarchy().addObject(PathObjects.createAnnotationObject(
        ROIs.createRectangleROI(x, y, 1600, 1600, ImagePlane.getDefaultPlane())))
    e.saveImageData(d)
}}
project.syncChanges()
qupath.getImageData()?.setChanged(false)   // the scratch image is never saved; no "Save changes?" prompt
fx {{ qupath.setProject(project); qupath.openImageEntry(project.getImageList()[0]) }}
return project.getImageList().size()''')
    time.sleep(3)
    select_first_annotation(q)
    open_dialog(q)
    set_controls(q, BASE + FLOW)
    close_dialogs(q)
    open_dialog(q)
    q.call("qupath_click", text="Run across project…", window=DIALOG)
    q.call("qupath_wait", text="Run analysis", window=BATCH, timeout_s=30)
    q.call("qupath_click", text="All project images (2)", window=BATCH)
    q.call("qupath_click", text="Inside every area annotation", window=BATCH)
    mark = log_mark()
    q.call("qupath_click", text="Run analysis", window=BATCH)
    q.call("qupath_wait", text="Batch targets", timeout_s=60)
    q.call("qupath_key", keys="Enter", window="Batch targets")
    q.call("qupath_wait", text="Finished.", window=BATCH, timeout_s=1800)
    summary = [l for l in q.call("qupath_describe", window=BATCH, limit=80).splitlines() if "Finished." in l]
    counts, _ = q.groovy('''def p = qupath.getProject()
return groovy.json.JsonOutput.toJson(p.getImageList().collectEntries { e ->
    def d = e.readImageData()
    [e.getImageName(), d.getHierarchy().getDetectionObjects().count { it.getPathClass()?.toString() == "Fiber" }] })''')
    counts = json.loads(counts)
    wait_log(mark, "Image data written")
    fails = []
    if any(v == 0 for v in counts.values()) or len(counts) != 2:
        fails.append(f"per-image fiber counts {counts}")
    # Two regions of one image are the same kind and scale, though only one of them was ever opened.
    recs = run_records(proj)
    wrong = [(c["guard"], c["subject"]) for c in (recs[-1]["checks"] if recs else []) if c["guard"] in ("G3", "G8")
             and c["status"] != "passed"]
    if not recs or wrong:
        fails.append(f"run checks on a uniform batch: {len(recs)} record(s), not passed: {wrong}")
    # One global scale: every region's norm= line in the run's own log (not QuPath's) must carry
    # the same intensity mapping; only the region differs.
    logs = sorted(glob.glob(os.path.join(proj, "logs", "fiber-analysis", "*-client.txt")))
    keys = ("thr_native", "whitePoint", "pixels")
    norms = []
    for l in (open(logs[-1], errors="replace").read().splitlines() if logs else []):
        if " r" in l and ": norm=" in l:
            kv = dict(t.split("=", 1) for t in l.split(": norm=", 1)[1].split() if "=" in t)
            norms.append(tuple(kv.get(k) for k in keys))
    if len(norms) != 2:
        fails.append(f"expected 2 per-region norm= lines in the run log, found {len(norms)}")
    elif len(set(norms)) != 1:
        fails.append(f"images normalized on different scales: {norms}")
    if not summary:
        fails.append("no 'Finished.' summary in the batch dialog")
    close_dialogs(q)
    q.groovy('fx { qupath.setProject(null) }\nreturn "ok"')
    open_image(q)
    # The summary ends with the run's timestamped log file name; keep only the counts.
    text = summary[0].split("Finished.", 1)[1].split("Log:", 1)[0].strip(' ."') if summary else None
    return {"counts": counts, "summary": text}, fails


def s_batch_skips_other_unit(q):
    """Batch over a calibrated and an uncalibrated image: the one in the other unit is skipped."""
    # The dialog's distances are in ITS image's unit; read as the other unit they would be wrong
    # (16 um of seed spacing taken as 16 px), so Run across project must skip that image and say so.
    proj = os.path.join(CONFIG["workdir"], "proj_units")
    q.groovy(f'''import qupath.lib.projects.Projects
import qupath.lib.images.servers.ImageServers
import qupath.lib.images.servers.ImageServerMetadata
import qupath.lib.objects.PathObjects
import qupath.lib.roi.ROIs
import qupath.lib.regions.ImagePlane
def dir = new File("{proj}")
if (dir.exists()) dir.deleteDir()
dir.mkdirs()
def project = Projects.createProject(dir, java.awt.image.BufferedImage)
def uri = new File("{CONFIG['image']}").toURI()
[["calibrated", true], ["uncalibrated", false]].each {{ n, keep ->
    def e = project.addImage(ImageServers.buildServer(uri).getBuilder())
    e.setImageName("liver_" + n)
    def d = e.readImageData()
    if (!keep) {{
        d.updateServerMetadata(new ImageServerMetadata.Builder(d.getServer().getMetadata())
            .pixelSizeMicrons(Double.NaN, Double.NaN).build())
    }}
    d.getHierarchy().addObject(PathObjects.createAnnotationObject(
        ROIs.createRectangleROI(4000, 2500, 1600, 1600, ImagePlane.getDefaultPlane())))
    e.saveImageData(d)
}}
project.syncChanges()
qupath.getImageData()?.setChanged(false)
fx {{ qupath.setProject(project); qupath.openImageEntry(project.getImageList()[0]) }}
return project.getImageList().size()''')
    time.sleep(3)
    select_first_annotation(q)
    open_dialog(q)
    set_controls(q, BASE + FLOW)
    close_dialogs(q)
    open_dialog(q)
    q.call("qupath_click", text="Run across project…", window=DIALOG)
    q.call("qupath_wait", text="Run analysis", window=BATCH, timeout_s=30)
    q.call("qupath_click", text="All project images (2)", window=BATCH)
    q.call("qupath_click", text="Inside every area annotation", window=BATCH)
    mark = log_mark()
    q.call("qupath_click", text="Run analysis", window=BATCH)
    q.call("qupath_wait", text="Batch targets", timeout_s=60)
    q.call("qupath_key", keys="Enter", window="Batch targets")
    q.call("qupath_wait", text="Finished.", window=BATCH, timeout_s=1800)
    shown = q.call("qupath_describe", window=BATCH, limit=80)
    counts, _ = q.groovy('''def p = qupath.getProject()
return groovy.json.JsonOutput.toJson(p.getImageList().collectEntries { e ->
    def d = e.readImageData()
    [e.getImageName(), d.getHierarchy().getDetectionObjects().count { it.getPathClass()?.toString() == "Fiber" }] })''')
    counts = json.loads(counts)
    fails = []
    if counts.get("liver_calibrated", 0) == 0:
        fails.append(f"the calibrated image got no fibers: {counts}")
    if counts.get("liver_uncalibrated", 0) != 0:
        fails.append(f"the uncalibrated image was traced with micron settings: {counts}")
    if "no pixel size, and the settings are in µm" not in shown:
        fails.append("the batch dialog does not say why the uncalibrated image was skipped")
    close_dialogs(q)
    q.groovy('fx { qupath.setProject(null) }\nreturn "ok"')
    open_image(q)
    return None, fails


def snap_failure(q, name, run_dir):
    """Save every open QuPath window (dialogs and the viewer) as they are when a scenario fails.

    Uses qupath-mcp's snap() helper, which writes full-size PNGs to its own folder
    (-Dqupath.driver.out, else the JVM temp dir); they are moved into this run's folder.
    """
    import shutil
    try:
        paths = json.loads(q.groovy(f'''def files = snap("{name}")
return groovy.json.JsonOutput.toJson(files.collect {{ it.getAbsolutePath() }})''')[0])
    except Exception as ex:  # noqa: BLE001 - evidence is best effort; never mask the failure
        return [f"(could not snap: {ex})"]
    os.makedirs(run_dir, exist_ok=True)
    kept = []
    # The screenshots show only the part of a scrolling dialog that is in view; the text outline has
    # every control and its value, for a few KB.
    for title in (DIALOG, BATCH):
        try:
            text = q.call("qupath_describe", window=title, limit=500)
        except RuntimeError:
            continue
        dest = os.path.join(run_dir, f"{name}-{title.replace(' ', '_')}.txt")
        with open(dest, "w") as f:
            f.write(text)
        kept.append(dest)
    for p in paths:
        dest = os.path.join(run_dir, os.path.basename(p))
        try:
            shutil.move(p, dest)
            kept.append(dest)
        except OSError:
            kept.append(p)
    return kept


def select_first_annotation(q):
    q.groovy('''def h = qupath.getImageData().getHierarchy()
fx { h.getSelectionModel().setSelectedObject(h.getAnnotationObjects()[0]) }
return "ok"''')


def s_large_postprocess(q):
    """Enough fibers to take the blocked post-process path (> 20,000) and check it completes."""
    reset_hierarchy(q, rects=[(0, 0, 10320, 7720)])
    open_dialog(q)
    set_controls(q, BASE + CENTERLINE + [("set", "Parallel tiles", 6),
                                         ("set", "Use whole image (ignore selection)", "true"),
                                         ("set", "Background threshold", 3500),
                                         ("set", "Min fiber length (um)", 3)])
    lines = apply_dialog(q, timeout=5400)
    fp = fingerprint(q)
    set_controls(q, [("set", "Use whole image (ignore selection)", "false"), ("set", "Parallel tiles", 1)])
    fails = []
    blocked = [l.split(" - ", 1)[-1].strip() for l in lines if "Post-process in blocks:" in l]
    passes = [l.split(" - ", 1)[-1].strip() for l in lines if "Post-process pass" in l]
    broken = [l for l in lines if "post-process failed" in l]
    fp["blocked"] = blocked[-1] if blocked else None
    fp["passes"] = passes[-2:]
    if not blocked:
        raw = [l for l in lines if "Post-process:" in l]
        n_raw = int(raw[-1].split("Post-process:", 1)[1].split()[0]) if raw else 0
        fails.append(f"blocked path not taken ({n_raw} raw fibers; it needs > 20000 -- lower the threshold)")
    elif len(passes) < 2:
        fails.append(f"blocked post-process logged {len(passes)} of its 2 passes")
    if broken:
        fails.append(f"{len(broken)} block(s) failed and were kept unstitched")
    return fp, fails


WARNING_TEXTS = '''def ws = fx { javafx.stage.Window.windows.findAll { it instanceof javafx.stage.Stage && it.showing && it.title?.endsWith("- Warning") } }
return groovy.json.JsonOutput.toJson(fx { ws.collect { w -> w.scene.root.lookupAll(".label").collect { it.text }.unique().join("\\n") } })'''


def warnings(q):
    """Text of every end-of-run warning window now open."""
    return json.loads(q.groovy(WARNING_TEXTS)[0])


def failed_tiles_warning(q):
    return [t for t in warnings(q) if "tiles failed" in t]


def close_warnings(q):
    q.groovy('''fx { javafx.stage.Window.windows.findAll { it instanceof javafx.stage.Stage && it.title?.endsWith("- Warning") }.each { it.close() } }
return 1''')


ADAPTIVE = '''def P = qupath.ext.fibertracing.FiberSocketPreferences
try { P.adaptiveDenseTilesProperty().set(%s) } catch (MissingMethodException ex) { return "missing" }
return "ok"'''


def s_dense_tiles_fail_unless_adaptive(q):
    """FIRE tiles it cannot trace at the user's threshold fail and are reported, unless adaptive thresholding is allowed."""
    reset_hierarchy(q, rects=[(4000, 2500, 1600, 1600)])
    open_dialog(q)
    fails, fp = [], {}
    try:
        # A connected-web cap far below any tile's skeleton makes every FIRE tile "too connected".
        set_controls(q, BASE + FIRE + [("set", "Connected-web cap (skel px)", 1000)])
        if q.groovy(ADAPTIVE % "false")[0] == "missing":
            fails.append("no 'Allow adaptive thresholding in dense tiles' preference")
        apply_dialog(q)
        fp["off"] = fingerprint(q)["n"]
        warned = failed_tiles_warning(q)
        if fp["off"] != 0:
            fails.append(f"adaptive OFF: {fp['off']} fibers traced; every tile should have failed")
        if not warned:
            fails.append("adaptive OFF: no end-of-run warning about failed tiles")
        close_warnings(q)
        if q.groovy(ADAPTIVE % "true")[0] == "ok":
            apply_dialog(q)
            fp["on"] = fingerprint(q)["n"]
            if fp["on"] == 0:
                fails.append("adaptive ON: no fibers; tiles should trace at a raised threshold")
            if failed_tiles_warning(q):
                fails.append("adaptive ON: a failed-tiles warning appeared")
    finally:
        q.groovy(ADAPTIVE % "false")
        set_controls(q, [("set", "Connected-web cap (skel px)", 200000)])
    return fp, fails


CHECKS_PREF = '''def P = Class.forName("qupath.ext.fibertracing.RunCheckPreferences", true, qupath.ext.fibertracing.FiberTracing.classLoader)
def m = P.getDeclaredMethod("%s"%s); m.setAccessible(true)
m.invoke(null%s).set(%s); return 1'''


def run_records(proj):
    """The checks blocks in a project's runs.json, oldest first."""
    path = os.path.join(proj, "logs", "fiber-analysis", "runs.json")
    return [r["checks"] for r in map(json.loads, open(path)) if "checks" in r] if os.path.exists(path) else []


def preview_scope(q, scope):
    """Choose what Preview fibers traces: "One tile (fast)" or "Whole region". QuPath remembers it."""
    got = q.groovy('''return fx { def b = window("%s").scene.root.lookupAll(".choice-box").find { "%s" in it.items }
    b.value = "%s"; b.value }''' % (DIALOG, scope, scope))
    assert scope in str(got), got


def s_run_checks(q):
    """Run checks: one warning per run, recorded, no popup for a preview, and never a change to the fibers."""
    proj = os.path.join(CONFIG["workdir"], "proj2")   # made by batch_two_images
    fails, fp = [], {}
    if not os.path.exists(os.path.join(proj, "project.qpproj")):
        s_batch_two_images(q)
    q.groovy(f'''def p = qupath.lib.projects.ProjectIO.loadProject(new File("{proj}/project.qpproj"), java.awt.image.BufferedImage)
qupath.getImageData()?.setChanged(false)
fx {{ qupath.setProject(p); qupath.openImageEntry(p.getImageList()[0]) }}; return 1''')
    time.sleep(3)
    select_first_annotation(q)
    master = lambda v: q.groovy(CHECKS_PREF % ("enabledProperty", "", "", v))  # noqa: E731
    try:
        open_dialog(q)
        set_controls(q, BASE + FLOW)
        # Pretend the threshold (6682) was set on another kind of image, so G3 must fire.
        other = '{"threshold":6682.0,"channel":"SHG","pixel_type":"FLOAT32","image_type":"OTHER","name":"other.tif"}'
        q.groovy(CHECKS_PREF % ("thresholdImageProperty", "", "", "'" + other + "'"))
        for state in ("true", "false"):
            master(state)
            before = len(run_records(proj))
            apply_dialog(q)
            time.sleep(1)
            shown, recs = warnings(q), run_records(proj)[before:]
            fp[state] = strip_ids(fingerprint(q))
            close_warnings(q)
            if len(recs) != 1:
                fails.append(f"checks {state}: {len(recs)} records in runs.json, expected 1")
                continue
            fired = sorted(c["guard"] for c in recs[0]["checks"] if c["fired"])
            codes = sorted(c["guard"] for c in recs[0]["checks"])
            if codes != sorted(["G1", "G2", "BG", "G3", "G4", "G5", "G6", "G7", "G8"]):
                fails.append(f"checks {state}: record holds {codes}")
            if state == "true" and ("G3" not in fired or len(shown) != 1 or "Wrong kind of image (G3)" not in shown[0]):
                fails.append(f"checks on: fired {fired}, windows {shown}")
            if state == "false" and (fired or shown or any(c["on"] for c in recs[0]["checks"])):
                fails.append(f"checks off: fired {fired}, windows {shown}")
        if fp.get("true") != fp.get("false"):
            fails.append(f"the checks changed the fibers: {diff(fp.get('true'), fp.get('false'))}")
        master("true")
        preview_scope(q, "One tile (fast)")
        q.call("qupath_click", text="Preview fibers  ▶", window=DIALOG)
        time.sleep(1)
        q.call("qupath_wait", text="fibers in 1 preview tile", window=DIALOG, timeout_s=300)
        text = q.call("qupath_describe", window=DIALOG, limit=400)
        if "Wrong kind of image (G3)" not in text:
            fails.append("preview: the status line does not name the check that fired")
        if warnings(q):
            fails.append("preview: a warning window opened")
    finally:
        master("true")
        close_warnings(q)
        q.groovy(CHECKS_PREF % ("thresholdImageProperty", "", "", "''"))
        close_dialogs(q)
        q.groovy('''qupath.getImageData()?.setChanged(false); fx { qupath.setProject(null) }; return 1''')
        open_image(q)
    return fp.get("true"), fails


def s_white_point_only_for_flow(q):
    """The White point shows only for Flow (or with ridge enhancement), and a value saved for Flow
    changes nothing in FIRE and Centerline: same fibers, and the automatic value in the readout."""
    reset_hierarchy(q, rects=[(4000, 2500, 1600, 1600)])
    open_dialog(q)
    fails, fp = [], {}
    try:
        for name, tracer in (("fire", FIRE), ("centerline", CENTERLINE)):
            got = []
            for white in (0, 253916):  # 0 = 5 x the threshold of 6682
                set_controls(q, BASE + FLOW + [("set", "White point", white)])
                if not shown(q, "White point"):
                    fails.append("the White point is not shown for Flow")
                set_controls(q, tracer)
                if shown(q, "White point"):
                    fails.append(f"{name}: the White point is shown")
                apply_dialog(q)
                got.append(strip_ids(fingerprint(q)))
                close_warnings(q)
            fp[name] = got[0]
            if got[0] != got[1]:
                fails.append(f"{name}: {diff(got[0], got[1])}")
        set_controls(q, [("set", "Ridge enhancement (experimental)", "true")])
        if not shown(q, "White point"):
            fails.append("the White point is not shown with ridge enhancement")
        set_controls(q, [("set", "Ridge enhancement (experimental)", "false")])
    finally:
        set_controls(q, FLOW + [("set", "White point", 0)])
    return fp, fails


SHOWN = f'''return fx {{
    def root = window("{DIALOG}").scene.root
    def out = []
    root.lookupAll("*").each {{ n ->
        boolean row = n.getClass().simpleName in ["Label", "CheckBox"] && n.parent instanceof javafx.scene.layout.GridPane
        if (!row && !(n instanceof javafx.scene.control.TitledPane)) return
        for (def p = n; p != null; p = p.parent) if (!p.visible) return
        out << n.text
    }}
    groovy.json.JsonOutput.toJson(out)
}}'''

# Beginning of the label -> the tracers whose fibers it changes. Measured by changing each setting in turn.
TRACER_SETTINGS = {
    "Smoothing": "fire", "Detection preset": "fire", "Seed spacing": "fire", "Seed sensitivity": "fire",
    "Cross-link search box": "fire", "Max bend angle": "fire", "Angle-extend": "fire", "Max link angle": "fire",
    "Distance smoothing": "fire", "Link distance": "fire", "Nucleation": "fire", "Direction decay": "fire",
    "Beam regularization": "fire", "Density guard cap": "fire", "Seed-count cap": "fire",
    "Connected-web cap": "fire", "Tile timeout": "fire", "Jump-cut length": "fire", "Parameter tuning": "fire",
    "Objective preset": "",  # removed: a distance in um does not depend on the objective
    "Parallel fiber distance": "flow", "White point": "flow", "Parallel tiles": "flow centerline",
    "Jump-cut gap": "fire centerline", "Fiber mode": "",
    "Min fiber length": "fire flow centerline", "Max fiber width": "fire flow centerline",
    "Ridge enhancement": "fire flow centerline", "Tile-seam trim": "fire flow centerline",
    "Flow filter": "fire flow centerline", "Anti-flow check": "fire flow centerline",
    "Raw": "fire flow centerline", "Extra params": "fire flow centerline",
}


def shown(q, label):
    """Whether a setting whose label begins with this text is visible."""
    return any(t.startswith(label) for t in json.loads(q.groovy(SHOWN)[0]))


def s_only_applicable_settings_show(q):
    """Each tracer shows its own settings and no other; settings behind a checkbox follow it; and values
    set for FIRE change nothing in Flow."""
    reset_hierarchy(q, rects=[(4000, 2500, 1600, 1600)])
    open_dialog(q)
    fails, fp = [], {}
    behind = [("Exclude regions from fiber tracing", "Region to exclude", True), ("Two-pass (second threshold)", "2nd-pass threshold", True),
              ("Classify TACS relative to a boundary", "Boundary annotation", True),
              ("Raw mode \u2014 bypass all cleanup/guards", "Tile-seam trim", False)]
    try:
        for name, tracer in (("fire", FIRE), ("flow", FLOW), ("centerline", CENTERLINE)):
            set_controls(q, BASE + tracer)
            texts = [t.replace("\r\n", "\n") for t in json.loads(q.groovy(SHOWN)[0])]
            fp[name] = sorted(texts)
            for label, used_by in TRACER_SETTINGS.items():
                there = any(t.startswith(label) for t in texts)
                if there != (name in used_by.split()):
                    fails.append(f"{name}: '{label}' is {'shown' if there else 'missing'}")
        for box, label, when_ticked in behind:
            for ticked in (True, False):
                try:
                    set_controls(q, [("set", box, str(ticked).lower())])
                except Exception as ex:  # the control has another name in older builds
                    fails.append(f"no '{box}': {str(ex)[:60]}")
                    break
                if shown(q, label) != (ticked == when_ticked):
                    fails.append(f"'{label}' with '{box}' {'on' if ticked else 'off'}: wrong visibility")
        got = []
        for sigma, spacing in ((0, 16), (3, 40)):
            set_controls(q, FIRE + [("set", "Smoothing (sigma, px)", sigma),
                                    ("set", "Seed spacing (um, lower = denser seeding)", spacing)] + FLOW)
            apply_dialog(q)
            got.append(strip_ids(fingerprint(q)))
            close_warnings(q)
        fp["flow_fibers"] = got[0]
        if got[0] != got[1]:
            fails.append(f"hidden FIRE settings changed Flow: {diff(got[0], got[1])}")
    finally:
        set_controls(q, FIRE)
    return fp, fails


def s_dialog_is_readable(q):
    """The dialog opens at a usable size and, at that size, cuts off no label, button or chosen tracer."""
    reset_hierarchy(q, rects=[(4000, 2500, 1600, 1600)])
    close_dialogs(q)
    q.call("qupath_menu", path="Extensions>Fiber Tracing>Trace Fibers...")
    q.call("qupath_wait", text="Apply to chosen area", window=DIALOG, timeout_s=60)
    time.sleep(1)
    size, _ = q.groovy(f'''return fx {{ def w = window("{DIALOG}"); (int) w.width + "x" + (int) w.height }}''')
    w, h = map(int, str(size).strip().split("x"))
    fails = [] if w >= 880 and h >= 600 else [f"the dialog opened at {w} x {h}"]
    cut = {}
    for name, tracer in (("fire", FIRE), ("flow", FLOW), ("centerline", CENTERLINE)):
        set_controls(q, tracer)
        got, _ = q.groovy(f'''def root = window("{DIALOG}").scene.root
fx {{ root.lookupAll(".titled-pane").each {{ it.animated = false; it.expanded = true }} }}
sleep 500
return fx {{
    root.applyCss(); root.layout()
    def cut = []
    root.lookupAll("*").each {{ n ->
        if (!(n instanceof javafx.scene.control.Labeled) || !n.text || n.width <= 0 || n.disabled) return
        for (def p = n; p != null; p = p.parent) if (!p.visible || !p.managed && p.parent instanceof javafx.scene.layout.GridPane) return
        def drawn = n.lookup(".text")?.text
        if (drawn != null && drawn != n.text && drawn.endsWith("...")) cut << n.text
        else if (n.wrapText && n.height + 1 < n.prefHeight(n.width)) cut << n.text
    }}
    groovy.json.JsonOutput.toJson(cut.unique())
}}''')
        cut[name] = json.loads(got)
        if cut[name]:
            fails.append(f"{name}: cut off: {cut[name]}")
    return {"cut": cut}, fails


def s_straight_lines(q):
    """Four clean straight lines at 30 degrees over several tiles: every tracer keeps their length and angle."""
    import numpy as np
    import tifffile
    path = os.path.join(CONFIG["workdir"], "debris", "lines30.ome.tif")
    if not os.path.exists(path):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        yy, xx = np.mgrid[0:1500, 0:2000].astype(np.float32)
        a = np.full((1500, 2000), 50, np.float32)
        c, s_ = np.cos(np.pi / 6), -np.sin(np.pi / 6)  # image y grows downward
        for cy in (300, 600, 900, 1200):
            dx, dy = xx - 1000, yy - cy
            a += 3000 * np.exp(-((-dx * s_ + dy * c) ** 2) / 18) * (np.abs(dx * c + dy * s_) < 600)
        tifffile.imwrite(path, a.astype(np.uint16), ome=True,
                         metadata={"axes": "YX", "PhysicalSizeX": 0.25, "PhysicalSizeY": 0.25})
    out = json.loads(q.groovy('''def out = [:]
["fire", "flow", "centerline"].each { t ->
    def d = new qupath.lib.images.ImageData(qupath.lib.images.servers.ImageServers.buildServer(new File("%s").toURI()))
    qupath.ext.fibertracing.FiberTracing.detectFibers(d, [threshold: 500, downsample: 1, tracer: t, minLength: 15,
            whitePoint: 0, createDetections: true])
    def m = d.getHierarchy().getDetectionObjects().collect { it.getMeasurementList() }
    out[t] = [n: m.size(), length: m.sum { it.get("Length (um)") } ?: 0, angles: m.collect { it.get("Angle (deg)") }.sort()]
}
return groovy.json.JsonOutput.toJson(out)''' % path, timeout_s=300)[0])
    drawn = 4 * 1200 * 0.25
    fails = []
    for t, r in out.items():
        r["length"] = round(r["length"], 1)
        r["angles"] = [round(r["angles"][0], 1), round(r["angles"][-1], 1)] if r["angles"] else []
        if not 0.95 * drawn <= r["length"] <= 1.05 * drawn:
            fails.append(f"{t}: {r['length']} of {drawn} um traced")
        if r["angles"] and (r["angles"][0] < 28 or r["angles"][1] > 32):
            fails.append(f"{t}: angles {r['angles']}, drawn at 30")
    return out, fails


DEBRIS = (100, 100, 113, 113)   # x, y, w, h of the bright patch pasted into the test region
DEBRIS_MARGIN = 60              # fibers within this many px of the patch may legitimately change


def _debris_images():
    """Write the region (4000, 2500) 1600 x 1600 of the test image twice: as is, and with a 0.5 %
    patch of saturated "debris". Returns the two paths."""
    import numpy as np
    import tifffile
    out = os.path.join(CONFIG["workdir"], "debris")
    os.makedirs(out, exist_ok=True)
    clean, dirty = os.path.join(out, "clean.ome.tif"), os.path.join(out, "debris.ome.tif")
    if not (os.path.exists(clean) and os.path.exists(dirty)):
        with tifffile.TiffFile(CONFIG["image"]) as t:
            px = float(t.ome_metadata.split('PhysicalSizeX="')[1].split('"')[0])
            a = t.series[0].asarray()[2500:4100, 4000:5600].copy()
        meta = {"axes": "YX", "PhysicalSizeX": px, "PhysicalSizeY": px}
        tifffile.imwrite(clean, a, ome=True, metadata=meta)
        x, y, w, h = DEBRIS
        a[y:y + h, x:x + w] = 65535
        tifffile.imwrite(dirty, a, ome=True, metadata=meta)
    return clean, dirty


def s_debris_does_not_rescale(q):
    """A bright debris patch must not change the fibers traced elsewhere in the image (Flow)."""
    clean, dirty = _debris_images()
    code = '''
import qupath.lib.images.servers.ImageServers
import qupath.lib.images.ImageData
import qupath.ext.fibertracing.FiberTracing
def out = [:]
[clean: '%s', debris: '%s'].each { name, path ->
    def d = new ImageData(ImageServers.buildServer(path))
    FiberTracing.detectFibers(d, [threshold: 6682, downsample: 1, tracer: 'flow', minLength: 15,
            createDetections: true, clearExisting: true])
    out[name] = d.getHierarchy().getDetectionObjects().collect { o ->
        def r = o.getROI()
        [r.getBoundsX(), r.getBoundsY(), r.getBoundsX() + r.getBoundsWidth(),
         r.getBoundsY() + r.getBoundsHeight(), r.getLength()] }
}
return groovy.json.JsonOutput.toJson(out)''' % (clean, dirty)
    res = json.loads(q.groovy(code, timeout_s=300)[0])
    x, y, w, h = DEBRIS
    m = DEBRIS_MARGIN

    def away(f):
        return f[2] < x - m or f[0] > x + w + m or f[3] < y - m or f[1] > y + h + m

    def summary(fs):
        k = [f for f in fs if away(f)]
        return {"n": len(fs), "n_away": len(k), "len_away": round(sum(f[4] for f in k), 1)}
    fp = {"clean": summary(res["clean"]), "debris": summary(res["debris"])}
    c, d = fp["clean"], fp["debris"]
    fails = []
    if c["n_away"] == 0:
        fails.append("no fibers traced in the clean image")
    elif abs(c["n_away"] - d["n_away"]) > 1 or abs(c["len_away"] - d["len_away"]) > 0.01 * c["len_away"]:
        fails.append(f"debris changed the fibers away from it: {c['n_away']} fibers / {c['len_away']} px "
                     f"clean vs {d['n_away']} / {d['len_away']} px with debris")
    return fp, fails


SCENARIOS = {
    "flow_parallel": s_flow_parallel,
    "centerline_parallel": s_centerline_parallel,
    "fire_parallel_requested": s_fire_parallel_requested,
    "fire_smoothing": s_fire_smoothing,
    "headless_vs_dialog": s_headless_vs_dialog,
    "restrict_to_object": s_restrict_to_object,
    "tacs": s_tacs,
    "batch_two_images": s_batch_two_images,
    "batch_skips_other_unit": s_batch_skips_other_unit,
    "large_postprocess": s_large_postprocess,
    "debris_does_not_rescale": s_debris_does_not_rescale,
    "dense_tiles_fail_unless_adaptive": s_dense_tiles_fail_unless_adaptive,
    "run_checks": s_run_checks,
    "white_point_only_for_flow": s_white_point_only_for_flow,
    "only_applicable_settings_show": s_only_applicable_settings_show,
    "dialog_is_readable": s_dialog_is_readable,
    "straight_lines": s_straight_lines,
}


# ---- comparison -----------------------------------------------------------------------------

def strip_ids(fp):
    return {k: v for k, v in fp.items() if k != "run_ids"}


def diff(a, b, path=""):
    out = []
    if isinstance(a, dict) and isinstance(b, dict):
        for k in sorted(set(a) | set(b)):
            out += diff(a.get(k), b.get(k), f"{path}.{k}" if path else k)
    elif a != b:
        out.append(f"{path}: {a} -> {b}")
    return out


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("scenarios", nargs="*", help=f"subset of: {', '.join(SCENARIOS)}")
    ap.add_argument("--record", action="store_true", help="write the fingerprints to expected.json")
    a = ap.parse_args()
    names = a.scenarios or list(SCENARIOS)
    unknown = [n for n in names if n not in SCENARIOS]
    if unknown:
        sys.exit(f"unknown scenario(s): {unknown}")

    q = Mcp(CONFIG["port"])
    q.connect()
    os_name = q.groovy('return System.getProperty("os.name")')[0]
    print(f"QuPath on port {CONFIG['port']}: {os_name}")
    expected = {}
    if os.path.exists(CONFIG["expected"]):
        with open(CONFIG["expected"]) as f:
            expected = json.load(f)

    open_image(q)
    results, failed = {}, []
    run_dir = os.path.join(CONFIG["workdir"], "failures", time.strftime("%Y%m%d-%H%M%S"))
    for name in names:
        t0 = time.monotonic()
        print(f"--- {name}: {SCENARIOS[name].__doc__.strip()}")
        try:
            fp, fails = SCENARIOS[name](q)
        except Exception as ex:  # noqa: BLE001 - report and carry on with the next scenario
            fp, fails = None, [f"error: {ex}"]
            for path in snap_failure(q, name, run_dir):
                fails.append(f"saved: {path}")
            close_dialogs(q)
            try:
                open_image(q)
            except Exception:  # noqa: BLE001
                pass
        if fp is not None:
            results[name] = fp
            if not a.record and name in expected and expected[name] != fp:
                fails.append("fingerprint changed: " + "; ".join(diff(expected[name], fp)))
            elif not a.record and name not in expected:
                print("     (no recorded fingerprint; run with --record to add it)")
        if fails and not any(m.startswith("saved: ") for m in fails):
            for path in snap_failure(q, name, run_dir):
                fails.append(f"saved: {path}")
        status = "FAIL" if fails else "ok"
        print(f"     {status} in {time.monotonic() - t0:.0f}s")
        for m in fails:
            print(f"     - {m}")
        if fails:
            failed.append(name)

    if a.record:
        expected.update(results)
        with open(CONFIG["expected"], "w") as f:
            json.dump(expected, f, indent=2, sort_keys=True)
        print(f"recorded {len(results)} fingerprint(s) in {CONFIG['expected']}")
    print(f"\n{len(names) - len(failed)}/{len(names)} passed" + (f"; failed: {failed}" if failed else ""))
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
