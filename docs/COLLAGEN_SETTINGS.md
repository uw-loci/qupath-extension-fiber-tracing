# Collagen-detection settings reference

Every control in the **Trace Fibers** window, what it does, its units and default, and when to
change it.

**The window shows only the settings that have an effect.** Choose the **Tracer** first: each tracer
has its own settings, and the rest are hidden. A few settings also appear only when the box above
them is ticked. A hidden setting keeps its value and changes nothing. In the tables below, the
**Tracers** column says where each setting shows: *all*, or *FIRE*, *Flow*, *Centerline*.

| FIRE | Flow | Centerline |
|---|---|---|
| ![Fiber detection settings with FIRE](images/settings-fire.png) | ![Fiber detection settings with Flow](images/settings-flow.png) | ![Fiber detection settings with Centerline](images/settings-centerline.png) |

*The Fiber detection section with each tracer.*

The window is organized from top to bottom:

- **Exclude regions**: areas in which no fibers are reported (optional).
- **①  Thresholding**: what the tracer *sees* (live preview, no tracing).
- **②  Fiber detection**: the tracer and its settings, with a preview of the fibers.
- **Advanced settings**: rarely needed.
- **Advanced server settings**: cleanup of the traces, and FIRE's limits on dense tiles.
- **Parameter tuning (Suggest)**: automatic search for FIRE's settings. Shown for FIRE only.
- **Output options**: what is added to the image.

> **Units.** When your image has a pixel size (calibrated), every distance/length/width
> field is in **microns (µm)** and is converted to analysis pixels at run time — so changing
> the **Downsample** never changes the physical size you asked for. On an uncalibrated image
> the same fields are in **full-resolution pixels**, and their labels say `px`. Angles are
> always in **degrees**. The exceptions are four advanced FIRE settings that use FIRE's own
> units (see *Advanced settings*).
>
> The dialog remembers each distance **once per unit**: the values you last used on a calibrated
> image and the values you last used on an uncalibrated one are kept apart, and moving between
> the two kinds of image shows each its own set. A settings file saved on one kind of image and
> loaded on the other loads everything except the distances, and says so. **Run across
> project** skips any image whose calibration differs from the image the dialog is open on,
> and logs why, rather than read microns as pixels.

> **If you just want good settings:** set the Background threshold by eye (①) and click **Preview
> fibers**. Flow and Centerline have few other settings. For FIRE, trace a few real fibers as line
> annotations and click **Suggest parameters…**, which searches its settings for you.

---

## Exclude regions (optional)

Reports no fibers in the regions you choose, for example nuclei, which are birefringent and get traced
as short false circles. Tick **Exclude regions from fiber tracing** to show its settings.

| Setting | Default | What it does |
|---|---|---|
| **Objects in this image** / **GeoJSON file** | objects | Where the regions come from: detections or annotations in this image (optionally of one class), or a GeoJSON file exported from QuPath, for objects that belong to another image of the same tissue. |
| **Region to exclude** | nucleus | For cells: only the nucleus, or the whole cell. |
| **Grow regions** | 1 µm | Enlarges each region before it is applied. |
| **Drop fiber if ≥ (% inside)** | 50 % | Removes a fiber when at least this share of its length is inside a region. 0 turns the rule off. |
| **Trim fiber ends** | on | Removes the start and end of a fiber where they are inside a region. The middle is never trimmed. |
| **Also erase excluded regions** | off | Removes the regions from the image before tracing. A fiber that crosses a region is then cut in two. |

---

## ①  Thresholding (what the tracer sees)

These are **instant**: the violet mask updates live without tracing, so you set them by eye. The mask
shows exactly which pixels the tracer will treat as collagen.

| Setting | Tracers | Param | Default | What it does |
|---|---|---|---|---|
| **Objective preset** | all | - | Custom | Fills in Min fiber length, Seed spacing, Max fiber width and Link distance for an objective (10x to 63x). A starting point; check it with a preview. Needs an image with a pixel size. |
| **Collagen channel** | all | *(QuPath-side)* | channel 0 | Which image channel holds the collagen signal (e.g. SHG, or a collagen stain). Only this channel is analyzed. |
| **Downsample** | all | *(QuPath-side)* | auto (≈ longest side / 1200) | Resolution reduction before analysis. `1` = full resolution (small or high-magnification regions); `2-8` for large regions. Faster and coarser as it rises. |
| **Tile size** | all | - | - | Read-only: the physical size of the largest tile at this downsample. |
| **Smoothing (sigma)** | FIRE | `sigma_im` | 0 | Gaussian blur applied **before** thresholding and tracing. Raise to suppress noise; lower toward 0 to keep fine detail. (In analysis pixels: it is a blur radius, not a physical distance.) Flow and Centerline trace the unblurred image. |
| **Background threshold** | all | `thresh_im2` | your saved value (first use only: 80th percentile of the region) | Intensity cutoff in the image's **native** units (the values you see when mousing over the image). Pixels at or below it are background. The text below the box shows how much of the region is above it. **This is the single biggest lever**: get it right first using the mask. It stays the same when you move to another image, so use one value per imaging method and acquisition settings. |
| **Two-pass (second threshold)** | all | - | off | Traces twice, at the Background threshold and at the **2nd-pass threshold** (shown when ticked), and merges the two sets. A slightly **lower** second threshold picks up dim fibers beside bright ones; a **higher** one separates the strands of thick bright bundles. Takes twice as long. TACS is not classified in this mode. |

---

## ②  Fiber detection

**Preview fibers** traces one tile or the whole region (a few seconds) and draws the fibers over the
image. **Apply to chosen area** always does the full run and adds the fibers to the image.

![The Trace Fibers window with a preview of the traced fibers](images/trace-fibers-window.png)

*The threshold mask (violet) above, and the fibers that Flow traced below. Image: `real1.tif`, a second harmonic
generation test image from LOCI's [tme-quant](https://github.com/uw-loci/tme-quant) repository.*

| Setting | Tracers | Param | Default | What it does |
|---|---|---|---|---|
| **Tracer** | - | `tracer` | FIRE, or Flow without tme-quant | How fibers are found; see the [README](../README.md#tracers). |
| **Preview** (scope) | all | - | One tile (fast) | `One tile` traces just one tile. **Double-click the preview** to choose which one (yellow box). `Whole region` traces all tiles, joins them and classifies TACS (slower). |
| **Parallel fiber distance** | Flow | `flow_parallel_px` | 3 µm | The smallest sideways spacing between fibers traced through the **same** bundle. Lower traces more fibers per bundle. The fiber **count** and **density** follow this setting, so compare them only between images traced with the same value. |
| **White point** | Flow; all with Ridge enhancement | *(QuPath-side)* | 0 = 5 x the Background threshold | The brightness scale (native units) Flow uses to judge how clearly a fiber stands out from its surroundings: higher makes Flow stop sooner on faint fibers, lower makes it follow them further. The value in use is shown below the box. It also sets what the previews draw as white. It clips no pixel and does not move the threshold. Keep it the same for every image taken with the same method and settings. |
| **Detection preset** | FIRE | - | Custom | Sets Direction decay, Max bend angle and Seed spacing together for straight, average or wavy collagen. Changing any of the three returns it to Custom. |
| **Seed spacing** | FIRE | `thresh_LMPdist` | 16 µm | Minimum distance between fiber **start-points**. Larger gives fewer, more spread-out fibers and uses less memory; smaller gives denser detection. (Sets spacing, not the seed strength.) |
| **Seed sensitivity** | FIRE | `thresh_LMP` | 0.2 | How easily a point becomes a start-point. **Lower** accepts weaker spots: more seeds and more fibers. Raise to seed only the brightest cores. |
| **Cross-link search box** | FIRE | `s_xlinkbox` | 0.5 µm (3 px uncalibrated) | Search-box radius for finding nucleation points and cross-links. Larger merges nearby maxima into one seed; smaller keeps them separate. Small boxes followed the most hand-traced fibers in testing (before 0.3.2 the default was 6 µm). |
| **Max bend angle** | FIRE | `thresh_ext` | 60° | Largest turn the tracer may make **at each step**. **Raise to follow curvier collagen**; lower to keep only straighter fibers. *The most important setting for wavy collagen.* |
| **Angle-extend threshold** | FIRE | `thresh_dang_aextend` | 10° | Largest turn a fiber **end** may take while still being extended through a junction. |
| **Max link angle** | FIRE | `thresh_linka` | 30° | How far two fiber ends may differ in direction and still be **joined** into one fiber. Raise to link curvier fibers across gaps; lower for near-straight joins. Pairs with **Link distance**. |
| **Min fiber length** | all | `LL1` *(applied after tracing)* | 4 µm | Fibers shorter than this are discarded **after** tracing. Raise to drop specks and fragments; lower to keep short fibers. Before 0.3.2 the default was 15 µm, which discarded most real fibers in a hand-traced PDAC region (72 % of them were shorter). |

> **Max link angle vs CT-FIRE.** This control is a deviation-from-straight (0–90°); CT-FIRE's
> internal `thresh_linka` uses the 180−θ convention, so **30° here ≡ CT-FIRE 150**.

### TACS classification (optional, all tracers)

Needs tme-quant on the fiber server. The boundary and the zone width show when it is ticked.

| Setting | Param | Default | What it does |
|---|---|---|---|
| **Classify TACS relative to a boundary** | — | off | Classify each fiber by its Tumor-Associated Collagen Signature: **TACS-2** (straightened, parallel to the boundary) vs **TACS-3** (perpendicular, radiating away). Needs a boundary annotation inside the region with stroma around it. |
| **Boundary annotation** | — | first annotation | The tumor-stroma boundary outline (a separate annotation inside the region). Fibers are classified by angle + distance relative to it. |
| **TACS zone width** | `distance_threshold` | 100 µm | Fibers whose center is within this distance of the boundary are classified; farther ones are left unclassified. Widen to include more stroma; narrow to focus on the peritumoral rim. |

### Output options

| Setting | Default | What it does |
|---|---|---|
| **Create detections (not annotations)** | on | Add fibers as lightweight *detection* objects. Annotations are much slower in large numbers. |
| **Use whole image (ignore selection)** | off | Analyze the **entire image** with the current parameters instead of the selected annotation. Handy after tuning on a small region. While ticked, the dialog ignores the QuPath selection. |
| **Remove existing Fiber/TACS objects in the region first** | on | Before adding, delete previously-created `Fiber`/`TACS-1/2/3` objects whose center is inside the region, so repeated runs don't stack. Objects elsewhere are kept. |
| **Restrict to selected object (mask + clip)** | off | Ignores everything outside the selected object's outline and cuts fibers at it. Otherwise the whole rectangle around the object is analyzed. |
| **Save run log to project** | on | Writes a log of each run to `logs/fiber-analysis/` in the project folder. |

---

## Advanced settings

Defaults; leave them alone unless you have a reason. **Link distance** and **Max
fiber width** are in µm (calibrated) / full-res px (uncalibrated), like the main distances.
**Direction window**, **FIRE min length**, **Interp. spacing** and **Dangling prune** are FIRE
internals and use FIRE's own units and defaults: they are sent to FIRE exactly as typed, so they
do not follow the pixel size or the downsample. *Analysis px* means pixels of the image FIRE
receives, at the current **Downsample**.

| Setting | Tracers | Param | Default | What it does |
|---|---|---|---|---|
| **Distance smoothing** | FIRE | `sigma_d` | 0.3 | Extra smoothing of the internal distance map before seeds are placed. Raise (0.5–2) on noisy/faint collagen to merge broken ridges. The companion to **Smoothing**. |
| **Link distance** | FIRE | `thresh_linkd` | 2.6 µm (15 px uncalibrated) | Largest gap that can be bridged to join two fiber pieces. Raise to connect fragmented bundles; lower if separate fibers merge. 15 px is CT-FIRE's default; long links let FIRE jump between neighboring fibers (before 0.3.2 the default was 30 µm). |
| **Max fiber width** | all | `widMAX` | 40 µm | Drops detected fibers **wider** than this — rejects thick blob/vessel detections. Lower if wide artifacts slip through; set high (or max) to keep all. **0 disables it.** (Applied server-side after tracing.) |
| **Nucleation threshold** | FIRE | `thresh_Dxlink` | 1.0 | How strong a distance-map peak must be to seed a cross-link. (CT-FIRE GUI ships 1.5.) |
| **Direction decay** | FIRE | `lam_dirdecay` | 0.3 | How quickly the tracer's heading turns toward each new step (0-1). Higher follows curves; lower keeps the traces straight. |
| **Direction window** | FIRE | `s_fiberdir` | 4 vertices | How many vertices back along a fiber its local direction is taken from. A count, not a distance. Larger = smoother/steadier direction. Minimum 2. |
| **FIRE min length** | FIRE | `thresh_flen` | 15 analysis px | FIRE's *own* removal, during linking, of short fibers attached to the network at one end or not at all. Keep it at or below **Min fiber length** (the post-trace filter, in your unit), which is the length cut to tune. |
| **Interp. spacing** | FIRE | `s_maxspace` | 5 analysis px | Vertex spacing when interpolating each fiber centerline. Geometry only. |
| **Angle interval** | FIRE | `ang_interval` | 5° | Sampling interval used when computing per-fiber angles (orientation/TACS resolution). |
| **Beam regularization** | FIRE | `lambda` | 0.01 | Stiffness of the fiber interpolation (geometry only; doesn't change the count). |
| **Dangling prune** | FIRE | `thresh_dang_L` | 15 analysis px | Short spurs up to this length at a fiber end would be trimmed. Currently inactive: this build runs dangler removal in its MATLAB-faithful mode, which removes nothing. |
| **Ridge enhancement (experimental)** | all | `ridge_enable` | off | Traces a map of how line-like each pixel is, instead of the brightness. The Background threshold does not apply to that map; a fixed threshold is used. Shows the **White point** for every tracer. |
| **Extra params (JSON)** | all (see right) | — | — | Override any FIRE `value`-dict parameter directly, e.g. `{"thresh_Dxlink": 1.5, "lam_dirdecay": 0.7}`. These win over the controls above. Flow and Centerline read only `thresh_im2`, `LL1` and `widMAX`. See *Inert parameters* below. |

### Inert parameters

The server runs FIRE without the curvelet step, so these are **ignored** even if you set them in the JSON box:
`num_scales`, `coefficient_percentile` (curvelet-reconstruction only), `s_minstep`, `s_maxstep`,
`thresh_short_L`, `thresh_numv`. Unknown keys are ignored. (Full developer detail:
[PARAMETERS.md](PARAMETERS.md).)

---

## Advanced server settings

Cleanup of the traces, and FIRE's limits on dense tiles.

| Setting | Tracers | Default | What it does |
|---|---|---|---|
| **Raw mode** | all | off | Skips the cleanup, the limits and Ridge enhancement, to show what the tracer itself returns. Hides the settings it turns off. For checking a result, not for analysis. |
| **Density guard cap (% fg)** | FIRE | 35 % | A tile with more than this share of its pixels above the threshold is reported in the log as dense. |
| **Seed-count cap** | FIRE | 15000 | A tile that would get more seeds than this is traced with a larger Seed spacing. Raise it for dense, wavy collagen. |
| **Connected-web cap (skel px)** | FIRE | 200000 | A tile whose collagen is one connected network larger than this fails at once and is reported, because FIRE would run until the timeout. 0 turns it off. See also *Allow adaptive thresholding in dense tiles* below. |
| **Tile timeout (s)** | FIRE | 180 | A tile that takes longer is skipped and reported. |
| **Jump-cut length multiple** | FIRE | 4 | Cuts a fiber at a step longer than this many times its usual step. Lower cuts more. |
| **Jump-cut gap fraction** | FIRE, Centerline | 0.4 | Cuts a fiber where at least this share of a step is below the threshold. Lower cuts more. |
| **Parallel tiles** | Flow, Centerline | 1 | How many tiles are traced at once. 4 to 6 is the useful range; more is not faster. Each one uses more memory. |
| **Anti-flow check** | all | off | Adds the measurement *Anti-flow (deg)*: near 0 the fiber runs along the local collagen direction, near 90 across it. Removes nothing. |
| **Tile-seam trim (px)** | all | 3 | Removes short false segments that run along the edge of a tile. 0 turns it off. |
| **Remove cross-flow fibers** | all | on | Where the collagen is clearly oriented, removes fibers that run across it. Wavy fibers are kept. |
| **Flow filter coherence gate** | all | 0.55 | Shown when the filter above is on: how clearly oriented the collagen must be before it acts. Higher removes fewer fibers. |

---

## Parameter tuning (Suggest)

FIRE only.

**Suggest parameters…** searches the detection settings that have **no live preview** in two
stages and ranks the results: first **seed spacing, seed sensitivity, link distance and nucleation
threshold**, then **bend angle, link angle and cross-link search box**. Threshold,
smoothing and downsample are held **fixed** at your current values (you set those by eye in ①).

**Workflow:** ① set threshold/smoothing/downsample by eye → ② select the parent **area**
annotation → trace **all** real fibers inside it as **line** annotations (the search targets that
total count) → click **Suggest**. Disjoint annotations are pooled; only pixels inside the
annotation are used. Annotate ≥ ~8 fibers for a reliable target.

| Setting | Default | What it does |
|---|---|---|
| **Count tolerance (±%)** | ±15% | How close the detected count must be to your annotated count to score perfectly. Human annotation is imperfect, so a band beats an exact target. |
| **Refinement rounds** | 3 | Iterative zoom: after a coarse grid, the search re-centers a finer grid on the best detection settings and repeats, up to this many rounds (stops early once it stops improving). |
| **Disjoint pieces** | Flat union | How to combine the pieces of a multi-part annotation. `Flat union` pools all detected/ground-truth fibers into one total (recommended). `Area-weighted` weights each piece's quality terms by its area. |

Every combo is a **real FIRE run**, so keep the tuning region small. The results window is
non-modal: select a row to load its parameters (the mask updates live), **Preview selected** to
trace its fibers, and **Save measurements…** to append a TSV row so you can compare areas.

---

## Quick recipes for FIRE

| Symptom | Try |
|---|---|
| Wavy/curly collagen under-traced | Raise **Max bend angle** (→ 80°) and **Max link angle** (→ 50°); lower **Seed spacing**; raise **Direction decay** (→ 0.7). |
| Noisy/faint SHG, broken fibers | Raise **Smoothing** and **Distance smoothing** (0.5–2); lower **Nucleation threshold** (→ 1.0). |
| Too few fibers | Lower **Seed sensitivity** (→ 0.1) and **Seed spacing**; check the **Background threshold** isn't too high (look at the mask). |
| Dense network, too many short overlaps | Raise **Seed spacing**; raise **FIRE min length**. |
| Keep only long straight fibers | Raise **Min fiber length**; lower **Max bend angle** (→ 40°) and **Max link angle** (→ 10°). |
| Thick vessels detected as fibers | Lower **Max fiber width**. |

## QuPath Preferences (Preferences > Fiber Tracing)

| Preference | Default | What it does |
|---|---|---|
| **Allow adaptive thresholding in dense tiles** | off | Off: a tile that FIRE cannot trace at your threshold (too dense, one huge connected network of collagen, or FIRE crashed on it) fails, has no fibers, and a warning at the end of the run lists it. On: the server raises the threshold for that tile until it traces, so the tile gets fibers, but at a different threshold from the rest of the image. Flow and Centerline are not affected. |

## Run checks (Preferences > Fiber Tracing: Run checks)

After each run these checks look at the pixels that were analyzed and at the traced fibers. They only
warn and record; they never change a result. All are on by default.

| Check | Warns when | Default limit | What to do |
|---|---|---|---|
| **Threshold-sensitive (G1)** | moving the threshold from -10 % to +10 % changes the fiber area by more than this share of itself | 50 % | Repeat the comparison at a second threshold before trusting it. Common on sparse tissue. |
| **Debris (G2)** | the brightest 0.1 % of fiber pixels are more than this many times the median fiber pixel | 15 | Look for dust, folds or debris and use **Exclude regions**. |
| **Wrong kind of image (G3)** | the channel name, pixel type or image type differs from the image the threshold was set on | any difference | Set the threshold on an image of this kind. |
| **Saturated fiber (G4)** | more than this share of the fiber pixels are at the largest value the image's pixel type holds | 1 % | The brightness was lost when the image was taken; no setting brings it back. |
| **Empty area (G5)** | more than this share of the region is in 16 x 16 pixel blocks that are 0 in every channel | 5 % | Redraw the region to leave out area that was never imaged. |
| **Too few fibers for alignment (G6)** | the fibers share a direction no more than random directions do 1 time in 20 at that count | `sqrt(ln 20 / n)` | Do not call the region aligned. Pieces of one bundle count as separate fibers although they are not independent, so this warns too rarely. |
| **No fiber (G7)** | nothing in the region is above the threshold | - | Check the image and the threshold. |
| **Mixed batch (G8)** | the images of a batch are analyzed at different pixel sizes | 2 % | Results at different pixel sizes do not compare. Comparing with **earlier runs** is not covered: check their settings in `runs.json` yourself. |

A check that cannot be computed is recorded as "not checked" with the reason (for example, ridge
enhancement replaces the image, so the threshold does not apply to its pixels).

### Before you trust the numbers

Software cannot see these from one image:
- A threshold belongs to one imaging method and one set of acquisition settings. Exposure, detector
  gain, focus and tilt can change between scans.
- Polarization images depend on fiber direction as well as on the amount of collagen.
- Muscle, nerve and some cells are birefringent too, and are traced if they are above the threshold.
- Brighter collagen can be denser or better aligned. Compare the background first; do not normalize
  the difference away.
