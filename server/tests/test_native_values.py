"""Pixel values, threshold, Centerline lines and tile seams. No FIRE needed.

    cd server && python -m pytest tests -q
"""
import math
import os
import struct
import sys

import numpy as np
import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import fiber_socket_server as S  # noqa: E402

S.np = np
S._DEFAULT_PARAMS = S._FALLBACK_DEFAULT_PARAMS  # set at startup in a running server


def native(threshold, white, **kw):
    return dict(pixels="native", threshold=threshold, white_point=white, **kw)


@pytest.mark.parametrize("times", [5, 10, 38])
@pytest.mark.parametrize("threshold", [5.5, 5, 260, 398, 5500, 7412])
def test_16_bit_threshold_is_exactly_the_typed_one(threshold, times):
    v = np.arange(65536, dtype=np.uint16).reshape(256, 256)
    img, thr = S._to_work_scale(v, native(threshold, times * threshold))
    np.testing.assert_array_equal(img > thr, v > threshold)


@pytest.mark.parametrize("threshold", [0, 5, 5.5, 90, 254])
def test_8_bit_threshold_is_exactly_the_typed_one(threshold):
    v = np.arange(256, dtype=np.uint8).reshape(16, 16)
    img, thr = S._to_work_scale(v, native(threshold, max(1, 5 * threshold)))
    np.testing.assert_array_equal(img > thr, v > threshold)


def test_float_images_keep_fractions_and_ignore_nan():
    v = np.array([[0.10, 0.101, 0.2, np.nan, np.inf, -1.0]], np.float32)
    img, thr = S._to_work_scale(v, native(0.1, 0.5))
    assert (img > thr).tolist() == [[False, True, True, False, False, False]]


def test_values_above_the_white_point_stay_different():
    v = np.array([[1000, 5000, 20000, 65535]], np.uint16)
    img, _ = S._to_work_scale(v, native(200, 1000))
    assert np.all(np.diff(img[0]) > 0)
    np.testing.assert_allclose(img[0] / img[0, 0], [1, 5, 20, 65.535], rtol=1e-5)


def test_a_bright_pixel_does_not_change_the_others():
    v = np.full((8, 8), 300, np.uint16)
    w = v.copy()
    w[0, 0] = 65535
    m = native(200, 1000)
    np.testing.assert_array_equal(S._to_work_scale(v, m)[0][1:], S._to_work_scale(w, m)[0][1:])


def test_an_unknown_scale_is_refused_and_old_8_bit_clients_still_work():
    v16 = np.full((8, 8), 4000, np.uint16)
    for meta in ({}, {"prescaled": True}, {"pixels": "native"}, native(5, 0), native(float("nan"), 5)):
        with pytest.raises(ValueError):
            S._to_work_scale(v16, meta)
    img, thr = S._to_work_scale(np.full((8, 8), 200, np.uint8), {"prescaled": True})
    assert thr is None and np.all(img == 200)


def block(a, kind):
    return b"FTNV0001" + struct.pack("!III", kind, a.shape[1], a.shape[0]) + a.tobytes()


@pytest.mark.parametrize("kind,dtype", [(1, "<u1"), (2, "<u2"), (3, "<f4")])
def test_pixel_blocks_survive_the_trip(kind, dtype):
    a = (np.arange(35).reshape(5, 7) * 7).astype(dtype)
    b = S._decode_pixels(block(a, kind))
    np.testing.assert_array_equal(a, b)
    assert b.dtype == np.dtype(dtype)


def test_a_cut_off_or_unknown_block_is_refused():
    a = np.zeros((5, 7), "<u2")
    for bad in (block(a, 2)[:-1], block(a, 9)):
        with pytest.raises(ValueError):
            S._decode_pixels(bad)


@pytest.mark.parametrize("sigma", [0, 0.5, 1.0, 2.0])
@pytest.mark.parametrize("dims", [True, False])
def test_fire_gets_exactly_the_smoothed_mask(sigma, dims, monkeypatch):
    """FIRE keeps round(weight * blurred) > thresh_im2; it must equal blurred > threshold."""
    from scipy.ndimage import gaussian_filter
    monkeypatch.setattr(S, "_fire_smooth_dims", lambda: dims)
    img = np.random.default_rng(0).gamma(2.0, 12.0, (200, 200)).astype(np.float32)
    thr = 51.3
    p, sent = S._fire_input({"thresh_im2": thr, "sigma_im": sigma}, img)
    blur = (lambda a: gaussian_filter(a.astype(float), sigma)) if sigma else (lambda a: a.astype(float))
    weight = S._smoothing_center_weight(sigma) if sigma and dims else 1.0
    kept = np.floor(weight * blur(sent) + 0.5) > p["thresh_im2"]
    wrong = kept != (blur(img) > thr)
    # Only pixels within half a step of FIRE's rounding of the threshold may differ.
    assert np.all(np.abs(blur(img)[wrong] - thr) <= 1.0 / (S._FIRE_UPSCALE * weight))


def lines(angle, size=700, value=3000):
    yy, xx = np.mgrid[0:size, 0:size].astype(float)
    a = np.full((size, size), 50.0)
    c, s = math.cos(math.radians(angle)), -math.sin(math.radians(angle))
    for off in (-200, -70, 70, 200):
        dx, dy = xx - size / 2 + off * s, yy - size / 2 - off * c
        a += value * np.exp(-((-dx * s + dy * c) ** 2) / 18.0) * (np.abs(dx * c + dy * s) < 220)
    return np.rint(a).astype(np.uint16)


@pytest.mark.parametrize("angle", [0, 30, 45, 120])
@pytest.mark.parametrize("tracer", ["centerline", "flow"])
def test_clean_straight_lines_are_traced_whole(tracer, angle):
    fibers = S.analyze_real(lines(angle), native(500, 2500, tracer=tracer, overrides={"LL1": 80}))
    long = [f for f in fibers if f["length_arc"] > 380]
    assert len(long) == 4
    for f in long:
        assert min(abs(f["angle"] - angle), 180 - abs(f["angle"] - angle)) < 2


def test_centerline_does_not_depend_on_the_white_point():
    img = lines(30)
    runs = [S.analyze_real(img, native(500, 500 * k, tracer="centerline", overrides={"LL1": 40})) for k in (5, 10, 38)]
    assert [f["points"] for f in runs[0]] == [f["points"] for f in runs[1]] == [f["points"] for f in runs[2]]


def test_centerline_still_cuts_across_a_dark_gap():
    pts = [[10.0, 50.0], [60.0, 50.0], [140.0, 50.0], [190.0, 50.0]]
    img = np.zeros((100, 200), np.float32)
    img[45:56, 5:65] = img[45:56, 135:195] = 200
    out = S._split_bridging_fibers([{"points": pts}], img, 50.0, jump_mult=float("inf"))
    assert len(out) == 2


def test_short_pieces_at_a_seam_are_kept_for_the_stitch():
    img = np.full((300, 300), 50, np.uint16)
    img[98:103, 150:190] = 3000   # reaches the seam at x = 190
    img[200:205, 60:100] = 3000   # the same length, nowhere near it
    meta = native(500, 2500, tracer="centerline", overrides={"LL1": 80})
    assert S.analyze_real(img, meta) == []
    kept = S.analyze_real(img, dict(meta, seams_x=[190.0], seams_y=[]))
    assert len(kept) == 1 and abs(kept[0]["center"][1] - 100) < 5


def test_the_center_is_halfway_along_the_length():
    from fire_fibers import mid_point
    assert mid_point([[0, 0], [90, 0], [95, 0], [100, 0]]) == [50.0, 0.0]
    assert mid_point([[0, 0], [30, 0], [30, 70]]) == [30.0, 20.0]
    assert mid_point([[4, 5]]) == [4.0, 5.0]


@pytest.mark.parametrize("tracer", ["centerline", "flow"])
@pytest.mark.parametrize("seam", range(250, 451, 25))
def test_every_part_of_a_line_across_a_seam_is_kept_by_one_tile(tracer, seam):
    """Two tiles overlap by 96 px a side; each keeps the fibers whose center is on its side."""
    size, img = 700, lines(30)
    kept = []
    for x0, x1, mine in ((0, seam + 96, lambda x: x < seam), (seam - 96, size, lambda x: x >= seam)):
        meta = native(500, 2500, tracer=tracer, overrides={"LL1": 60}, seams_x=[float(seam - x0)], seams_y=[])
        for f in S.analyze_real(img[:, x0:x1], meta):
            if mine(f["center"][0] + x0):
                kept.append([[x + x0, y] for x, y in f["points"]])
    dense = np.concatenate([np.column_stack([np.interp(np.linspace(0, 1, 400), np.linspace(0, 1, len(k)), np.array(k)[:, c])
                                             for c in (0, 1)]) for k in kept])
    c, s = math.cos(math.radians(30)), -math.sin(math.radians(30))
    for off in (-200, -70, 70, 200):
        t = np.arange(-190, 191, 5.0)
        px, py = size / 2 - off * s + t * c, size / 2 + off * c + t * s
        d = np.hypot(px[:, None] - dense[:, 0], py[:, None] - dense[:, 1]).min(axis=1)
        assert (d < 8).mean() > 0.97, f"line {off}: {(d >= 8).sum() * 5} px missing"


def profile_line(along):
    """A horizontal line, 9 px wide, 500 px long, whose brightness along x is along(x)."""
    img = np.full((120, 600), 50.0)
    yy = np.abs(np.arange(120) - 60)
    for x in range(50, 550):
        img[yy <= 4, x] = along(x)
    return np.rint(img).astype(np.uint16)


def total(fibers):
    return sum(f["length_arc"] for f in fibers)


@pytest.mark.parametrize("tracer", ["centerline", "flow"])
def test_a_very_bright_fiber_that_dims_but_stays_bright_is_not_cut(tracer):
    img = profile_line(lambda x: 2000 if 290 <= x < 310 else 10000)  # threshold 500: the dip is 4 x that
    fibers = S.analyze_real(img, native(500, 2500, tracer=tracer, overrides={"LL1": 40}))
    assert len(fibers) == 1 and total(fibers) > 470


def test_centerline_loses_only_the_dark_seam_not_the_whole_segment():
    img = profile_line(lambda x: 600 if 290 <= x < 310 else 2400)
    fibers = S.analyze_real(img, native(500, 2500, tracer="centerline", overrides={"LL1": 40}))
    assert len(fibers) == 2 and total(fibers) > 440


def test_centerline_loses_only_the_dark_gap_not_the_whole_segment():
    img = np.zeros((100, 400), np.float32)
    img[45:56, 5:180] = img[45:56, 220:395] = 200
    out = S._split_bridging_fibers([{"points": [[10.0, 50.0], [185.0, 50.0], [215.0, 50.0], [390.0, 50.0]]}], img, 50.0,
                                   jump_mult=float("inf"), dips_only=True)
    assert len(out) == 2 and 330 < total(out) < 351


def across_tiles(img, core, tracer, min_px, area=True):
    """Trace a square image as 2 x 2 tiles and join the pieces, as the client does."""
    size, fibers = img.shape[0], []
    for tile, (cx, cy) in enumerate([(0, 0), (core, 0), (0, core), (core, core)]):
        x0, y0 = max(0, cx - 96), max(0, cy - 96)
        meta = native(500, 2500, tracer=tracer, overrides={"LL1": min_px},
                      seams_x=[float(core - x0)], seams_y=[float(core - y0)])
        if area:
            meta["core"] = [cx - x0, cy - y0, min(cx + core, size) - x0, min(cy + core, size) - y0]
        for f in S.analyze_real(img[y0:cy + core + 96, x0:cx + core + 96], meta):
            mx, my = f["center"][0] + x0, f["center"][1] + y0
            if cx <= mx < cx + core and cy <= my < cy + core:
                fibers.append(dict(f, tile=tile, center=[mx, my], points=[[x + x0, y + y0] for x, y in f["points"]]))
    out = S.postprocess_fibers(fibers, None, 0, True, 4.0, 6.0, 45.0, seams_x=[core], seams_y=[core])
    return [f for f in out if f["length_arc"] >= min_px]


@pytest.mark.parametrize("tracer", ["centerline", "flow"])
@pytest.mark.parametrize("angle", [0, 7, 30, 60, 90])
def test_a_line_across_tile_borders_is_traced_once(tracer, angle):
    """1000 px lines over 2 x 2 tiles; the one at offset 0 runs along a border at 0 and 90 degrees."""
    size = 1536
    yy, xx = np.mgrid[:size, :size] - size / 2
    c, s = math.cos(math.radians(angle)), math.sin(math.radians(angle))
    img, offsets = np.full((size, size), 50, np.uint16), (-450, -300, -150, 0, 150, 300, 450)
    for off in offsets:
        img[(np.abs(-xx * s + yy * c - off) <= 4) & (np.abs(xx * c + yy * s) <= 500)] = 2000
    out = across_tiles(img, size // 2, tracer, 40)
    n = len(offsets)
    assert (len(out), round(total(out) / (1000 * n), 3)) == (n, pytest.approx(1.0, abs=0.02))


def test_a_tile_returns_only_what_lies_in_its_own_area():
    core = [96, 96, 604, 604]
    out = S.analyze_real(lines(30), native(500, 2500, tracer="centerline", overrides={"LL1": 20}, core=core,
                                           seams_x=[96.0, 604.0], seams_y=[96.0, 604.0]))
    p = np.concatenate([np.array(f["points"]) for f in out])
    assert len(out) and p.min() >= 96 - 1e-6 and p.max() <= 604 + 1e-6
    for f in out:
        assert f["length_arc"] == pytest.approx(np.hypot(*np.diff(np.array(f["points"]), axis=0).T).sum())


def piece(points, tile, width):
    return dict(S._refit_fiber({"curvature": 0, "width": width, "width_median": width, "width_max": width,
                                "width_std": 0.0}, points), tile=tile)


def test_a_joined_fiber_is_measured_over_its_whole_length():
    """A 10 px straight stub and a 200 px wavy piece: the stub must not decide width or waviness."""
    stub = piece([[x, 0.0] for x in range(0, 11)], 0, 3.0)
    wavy = piece([[x, 3 * math.sin((x - 10) / 5)] for x in range(10, 211)], 1, 20.0)
    for pair in ([stub, wavy], [wavy, stub]):
        out, = S._stitch_fibers(pair, 6.0, 45.0)
        assert out["width"] == pytest.approx(20.0, abs=1.0) and out["width_max"] == 20.0
        assert out["curvature"] == pytest.approx(S._waviness_metrics(out["points"])["curvature"])
        assert out["curvature"] > 0


@pytest.mark.parametrize("dy, on_border, joined", [
    (5, True, True), (9, True, False), (5, False, True), (9, False, False)])
def test_ends_facing_each_other_straight_across_a_border_join_within_6_px(dy, on_border, joined):
    x = 100 if on_border else 90
    out = S._stitch_fibers([piece([[50, 0], [x, 0]], 0, 5.0), piece([[x, dy], [150, dy]], 1, 5.0)],
                           6.0, 45.0, seams_x=[100], seams_y=[])
    assert len(out) == (1 if joined else 2)


def test_a_line_at_a_shallow_angle_joins_across_9_px_of_border():
    """At 30 degrees to the border a 4.5 px sideways difference between tiles is 9 px along it."""
    c, s = math.cos(math.radians(30)), math.sin(math.radians(30))
    a, b = [[100 - 80 * c, 100 - 80 * s], [100, 100]], [[109, 100], [109 + 80 * c, 100 + 80 * s]]
    pieces = [piece(a, 0, 5.0), piece(b, 2, 5.0)]
    assert len(S._stitch_fibers(pieces, 6.0, 45.0, seams_x=[], seams_y=[100])) == 1
    assert len(S._stitch_fibers(pieces, 6.0, 45.0)) == 2


def test_an_end_joins_its_nearest_match():
    pieces = [piece([[50, 0], [100, 0]], 0, 5.0), piece([[100, 5], [150, 5]], 1, 5.0),
              piece([[100, 1], [150, 1]], 1, 5.0)]
    out = S._stitch_fibers(pieces, 6.0, 45.0, seams_x=[100], seams_y=[])
    assert sorted(f["points"][-1][1] for f in out) == [1, 5] and len(out) == 2
    assert max(out, key=lambda f: f["length_arc"])["points"][-1][1] == 1


@pytest.mark.parametrize("angle", [7, 15, 30, 60, 75])
def test_joining_at_a_border_adds_no_kink(angle):
    """The two tiles' paths differ by a few px at the border; the joined path must not jump there."""
    size = 1536
    yy, xx = np.mgrid[:size, :size] - size / 2
    c, s = math.cos(math.radians(angle)), math.sin(math.radians(angle))
    img = np.full((size, size), 50, np.uint16)
    for off in (-450, -300, -150, 150, 300, 450):
        img[(np.abs(-xx * s + yy * c - off) <= 4) & (np.abs(xx * c + yy * s) <= 500)] = 2000
    out = across_tiles(img, size // 2, "flow", 40)
    whole = S.analyze_real(img, native(500, 2500, tracer="flow", overrides={"LL1": 40}))
    assert len(out) == 6
    assert max(f["kink_max_deg"] for f in out) <= max(10.0, 1.5 * max(f["kink_max_deg"] for f in whole))


def test_ends_that_overlap_along_the_border_do_not_double_back():
    c, s = math.cos(math.radians(15)), math.sin(math.radians(15))
    a = [[107 - t * c, 100 - t * s] for t in np.linspace(80, 0, 54)]
    b = [[93 + t * c, 100 + t * s] for t in np.linspace(0, 80, 54)]
    out, = S._stitch_fibers([piece(a, 0, 5.0), piece(b, 2, 5.0)], 6.0, 45.0, seams_x=[], seams_y=[100])
    x = np.array(out["points"])[:, 0]
    assert (np.diff(x) > 0).all() or (np.diff(x) < 0).all()
