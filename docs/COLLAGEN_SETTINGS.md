# Collagen-detection settings reference

Every control in the **Fiber Tracing** dialog, what it does, its units and default, and
when to change it. The dialog is organised in three stages plus a tuner:

- **①  Thresholding** — what FIRE *sees* (live preview, no analysis).
- **②  Fiber detection** — how FIRE *traces* fibers (the slow step).
- **Advanced FIRE settings** — rarely-touched backend knobs.
- **Parameter tuning (Suggest)** — automatic search for the detection knobs.

> **Units.** When your image has a pixel size (calibrated), every distance/length/width
> field is in **microns (µm)** and is converted to analysis pixels at run time — so changing
> the **Downsample** never changes the physical size you asked for. On an uncalibrated image
> the same fields are in **full-resolution pixels**, and their labels say `px`. Angles are
> always in **degrees**. The exceptions are four advanced FIRE settings that use FIRE's own
> units (see *Advanced FIRE settings*).
>
> The dialog remembers each distance **once per unit**: the values you last used on a calibrated
> image and the values you last used on an uncalibrated one are kept apart, and moving between
> the two kinds of image shows each its own set. A settings file saved on one kind of image and
> loaded on the other loads everything except the distances, and says so. **Run across
> project** skips any image whose calibration differs from the image the dialog is open on,
> and logs why, rather than read microns as pixels.

> **If you just want good settings:** set Thresholding by eye (①), trace a few real fibers as
> line annotations, and click **Suggest parameters…** — it searches the detection knobs for you.

---

## ①  Thresholding (what FIRE sees)

These are **instant**: the red mask updates live with no server call, so you tune them by eye.
The mask shows exactly which pixels FIRE will treat as collagen.

| Setting | Param | Default | What it does |
|---|---|---|---|
| **Collagen channel** | *(QuPath-side)* | channel 0 | Which image channel holds the collagen signal (e.g. SHG, or a collagen stain). Only this channel is sent to the engine. |
| **Downsample** | *(QuPath-side)* | auto (≈ longest side / 1200) | Resolution reduction before analysis. `1` = full res (small/high-mag regions); `2–8` for large regions. The engine is tuned for ~500 px images, so whole slides need a higher value. Faster + coarser as it rises. |
| **Smoothing (sigma)** | `sigma_im` | 0 | Gaussian blur applied **before** thresholding and tracing. Raise to suppress noise/grain; lower toward 0 to keep fine detail. (In analysis pixels — it's a blur radius, not a physical distance.) |
| **Background threshold** | `thresh_im2` | your saved value (first use only: 80th percentile of the region) | Intensity cutoff in the image's **native** units (the values you see when mousing over the image). Pixels at/below it are background. The feedback label shows the % of the region above it. **This is the single biggest lever** — get it right first using the mask. It stays the same when you move to another image, so use one value per imaging method and acquisition settings. |
| **White point** | *(QuPath-side)* | 0 = 5 x the Background threshold | Intensity (native units) that becomes white in the image the tracers work on. Every image, region and tile is scaled from 0 to this value, the same for all of them, so brightness differences between images stay real and a bright speck of debris cannot dim the collagen around it (anything brighter clips to white). Raise it only if very bright bundles clip; keep it the same for every image taken with the same method and settings. |

---

## ②  Fiber detection (normal)

The expensive step. **"Preview fibers"** runs FIRE on the region (a few seconds); **"Add to
image"** always does the full tiled run.

| Setting | Param | Default | What it does |
|---|---|---|---|
| **Preview scope** | — | One tile (fast) | `One tile` traces just one tile for fast tuning — **double-click the fiber preview** to choose which tile (yellow box). `Whole region` traces all tiles + stitch + TACS (slower). |
| **Seed spacing** | `thresh_LMPdist` | 16 µm | Minimum distance between fiber **start-points**. Larger → fewer, more spread-out fibers and less memory; smaller → denser detection. (Sets spacing, not the seed strength.) |
| **Seed sensitivity** | `thresh_LMP` | 0.2 | How easily a point becomes a start-point. **Lower** accepts weaker spots → **more** seeds → more fibers; raise to seed only the brightest cores. |
| **Cross-link search box** | `s_xlinkbox` | 0.5 µm (3 px uncalibrated) | Search-box radius for finding nucleation points / cross-links. Larger merges nearby maxima into one seed; smaller keeps them separate. Small boxes followed the most hand-traced fibers in testing (before 0.3.2 the default was 6 µm). |
| **Max bend angle** | `thresh_ext` | 70° | Largest turn the tracer may make **at each step**. **Raise to follow curvier/wavier collagen**; lower to keep only straighter fibers. *The most important knob for tortuous collagen.* |
| **Angle-extend threshold** | `thresh_dang_aextend` | 10° | Largest turn a fiber **end** may take while still being extended through a junction. |
| **Max link angle** | `thresh_linka` | 30° | How far two fiber ends may differ in direction and still be **joined** into one fiber. Raise to link curvier fibers across gaps; lower for near-straight joins. Pairs with **Link distance**. |
| **Min fiber length** | `LL1` *(server filter)* | 4 µm | Fibers shorter than this are discarded **after** tracing, for every tracer. Raise to drop noise specks/fragments; lower to keep short fibers. Before 0.3.2 the default was 15 µm, which discarded most real fibers in a hand-traced PDAC region (72 % of them were shorter). |
| **Fiber mode** | `fiber_mode` | Merged fibers | `Merged fibers` joins traced pieces into whole continuous fibers (best for long bundles, most analyses). `Segments` keeps each traced piece separate. |

> **Max link angle vs CT-FIRE.** This control is a deviation-from-straight (0–90°); CT-FIRE's
> internal `thresh_linka` uses the 180−θ convention, so **30° here ≡ CT-FIRE 150**.

### TACS classification (optional)

| Setting | Param | Default | What it does |
|---|---|---|---|
| **Classify TACS relative to a boundary** | — | off | Classify each fiber by its Tumour-Associated Collagen Signature: **TACS-2** (straightened, parallel to the boundary) vs **TACS-3** (perpendicular, radiating away). Needs a boundary annotation inside the region with stroma around it. |
| **Boundary annotation** | — | first annotation | The tumour–stroma boundary outline (a separate annotation inside the region). Fibers are classified by angle + distance relative to it. |
| **TACS zone width** | `distance_threshold` | 100 µm | Fibers whose centre is within this distance of the boundary are classified; farther ones are left unclassified. Widen to include more stroma; narrow to focus on the peri-tumoural rim. |

### Output options

| Setting | Default | What it does |
|---|---|---|
| **Create detections (not annotations)** | off | Add fibers as lightweight *detection* objects instead of *annotations*. |
| **Use whole image (ignore selection)** | off | Analyze the **entire image** with the current parameters instead of the selected annotation. Handy after tuning on a small region. While ticked, the dialog ignores the QuPath selection. |
| **Remove existing Fiber/TACS objects in the region first** | on | Before adding, delete previously-created `Fiber`/`TACS-1/2/3` objects whose centre is inside the region, so repeated runs don't stack. Objects elsewhere are kept. |

---

## Advanced FIRE settings

Pipeline defaults — leave them alone unless you have a reason. **Link distance** and **Max
fiber width** are in µm (calibrated) / full-res px (uncalibrated), like the main distances.
**Direction window**, **FIRE min length**, **Interp. spacing** and **Dangling prune** are FIRE
internals and use FIRE's own units and defaults: they are sent to FIRE exactly as typed, so they
do not follow the pixel size or the downsample. *Analysis px* means pixels of the image FIRE
receives, at the current **Downsample**.

| Setting | Param | Default | What it does |
|---|---|---|---|
| **Distance smoothing** | `sigma_d` | 0.3 | Extra smoothing of the internal distance map before seeds are placed. Raise (0.5–2) on noisy/faint collagen to merge broken ridges. The companion to **Smoothing**. |
| **Link distance** | `thresh_linkd` | 2.6 µm (15 px uncalibrated) | Largest gap that can be bridged to join two fiber pieces. Raise to connect fragmented bundles; lower if separate fibers merge. 15 px is CT-FIRE's default; long links let FIRE jump between neighboring fibers (before 0.3.2 the default was 30 µm). |
| **Max fiber width** | `widMAX` | 40 µm | Drops detected fibers **wider** than this — rejects thick blob/vessel detections. Lower if wide artefacts slip through; set high (or max) to keep all. **0 disables it.** (Applied server-side after tracing.) |
| **Nucleation threshold** | `thresh_Dxlink` | 1.0 | How strong a distance-map peak must be to seed a cross-link. (CT-FIRE GUI ships 1.5.) |
| **Direction decay** | `lam_dirdecay` | 0.5 | How strongly the tracer keeps its current heading vs. following the local ridge (0–1). Higher tracks persistent curves; lower reacts to sharp bends. |
| **Direction window** | `s_fiberdir` | 4 vertices | How many vertices back along a fiber its local direction is taken from. A count, not a distance. Larger = smoother/steadier direction. Minimum 2. |
| **FIRE min length** | `thresh_flen` | 15 analysis px | FIRE's *own* removal, during linking, of short fibers attached to the network at one end or not at all. Keep it at or below **Min fiber length** (the post-trace filter, in your unit), which is the length cut to tune. |
| **Interp. spacing** | `s_maxspace` | 5 analysis px | Vertex spacing when interpolating each fiber centerline. Geometry only. |
| **Angle interval** | `ang_interval` | 5° | Sampling interval used when computing per-fiber angles (orientation/TACS resolution). |
| **Beam regularisation** | `lambda` | 0.01 | Stiffness of the fiber interpolation (geometry only; doesn't change the count). |
| **Dangling prune** | `thresh_dang_L` | 15 analysis px | Short spurs up to this length at a fiber end would be trimmed. Currently inactive: this build runs dangler removal in its MATLAB-faithful mode, which removes nothing. |
| **Extra params (JSON)** | — | — | Override any FIRE `value`-dict parameter directly, e.g. `{"thresh_Dxlink": 1.5, "lam_dirdecay": 0.7}`. These win over the controls above. See *Inert parameters* below. |

### Inert parameters (no effect in this FIRE-only build)

The server runs the FIRE-only path, so these are **ignored** even if you set them in the JSON box:
`num_scales`, `coefficient_percentile` (curvelet-reconstruction only), `s_minstep`, `s_maxstep`,
`thresh_short_L`, `thresh_numv`. Unknown keys are ignored. (Full developer detail:
[PARAMETERS.md](PARAMETERS.md).)

---

## Parameter tuning (Suggest)

**Suggest parameters…** grid-searches the four detection knobs that have **no live preview** —
**seed spacing, seed sensitivity, bend angle, link angle** — and ranks the results. Threshold,
smoothing and downsample are held **fixed** at your current values (you set those by eye in ①).

**Workflow:** ① set threshold/smoothing/downsample by eye → ② select the parent **area**
annotation → trace **all** real fibers inside it as **line** annotations (the search targets that
total count) → click **Suggest**. Disjoint annotations are pooled; only pixels inside the
annotation are used. Annotate ≥ ~8 fibers for a reliable target.

| Setting | Default | What it does |
|---|---|---|
| **Count tolerance (±%)** | ±15% | How close the detected count must be to your annotated count to score perfectly. Human annotation is imperfect, so a band beats an exact target. |
| **Refinement rounds** | 3 | Iterative zoom: after a coarse grid, the search re-centres a finer grid on the best detection settings and repeats, up to this many rounds (stops early once it stops improving). |
| **Disjoint pieces** | Flat union | How to combine the pieces of a multi-part annotation. `Flat union` pools all detected/ground-truth fibres into one total (recommended). `Area-weighted` weights each piece's quality terms by its area. |

Every combo is a **real FIRE run**, so keep the tuning region small. The results window is
non-modal: select a row to load its parameters (the mask updates live), **Preview selected** to
trace its fibres, and **Save measurements…** to append a TSV row so you can compare areas.

---

## Quick recipes

| Symptom | Try |
|---|---|
| Wavy/curly collagen under-traced | Raise **Max bend angle** (→ 80°) and **Max link angle** (→ 50°); raise **Direction decay** (→ 0.7). |
| Noisy/faint SHG, broken fibers | Raise **Smoothing** and **Distance smoothing** (0.5–2); lower **Nucleation threshold** (→ 1.0). |
| Too few fibers | Lower **Seed sensitivity** (→ 0.1) and **Seed spacing**; check the **Background threshold** isn't too high (look at the mask). |
| Dense network, too many short overlaps | Raise **Seed spacing**; raise **FIRE min length**. |
| Keep only long straight fibers | Raise **Min fiber length**; lower **Max bend angle** (→ 60°) and **Max link angle** (→ 10°). |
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
| **Clipped collagen (G4)**, saturated image | more than this share of the fiber pixels are at the image's largest value (every tracer) | 1 % | The brightness was lost when the image was taken; no setting brings it back. |
| **Clipped collagen (G4)**, White point | more than this share of the fiber pixels are at or above the White point (Flow tracer only) | 5 % | Flow's traces can change: compare the result at a second White point, and use one value for every image. Raising it also moves the threshold up slightly, so check the "% above" readout. |
| **Empty area (G5)** | more than this share of the region is in 16 x 16 pixel blocks that are 0 in every channel | 5 % | Redraw the region to leave out area that was never imaged. |
| **Too few fibers for alignment (G6)** | the fibers share a direction no more than random directions do 1 time in 20 at that count | `sqrt(ln 20 / n)` | Do not call the region aligned. Pieces of one bundle count as separate fibers although they are not independent, so this warns too rarely. |
| **No fiber (G7)** | nothing in the region is above the threshold | - | Check the image and the threshold. |
| **Mixed batch (G8)** | the images of a batch are analyzed at different pixel sizes | 2 % | Results at different pixel sizes do not compare. Comparing with **earlier runs** is not covered: check their settings in `runs.json` yourself. |

The 5 % limit for the White point is a judgment between two measurements on second-harmonic (SHG)
images: with 5 % of the fiber pixels clipped, Flow's traces changed little more than by chance; with
20-24 %, about a quarter of them changed. FIRE and Centerline did not change beyond chance.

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
