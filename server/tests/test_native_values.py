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
