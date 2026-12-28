#!/usr/bin/env python3
"""Take the pictures of the Trace Fibers window used in the docs.

    MCP_PORT=51516 python3 doc_images.py /path/to/tme-quant/tests/test_images/real1.tif

Writes trace-fibers-window.png, settings-<tracer>.png and tile-mask-and-fibers.png to docs/images. Use an image that may be public.
Needs QuPath with the MCP server and a running fiber server, like regress.py.
"""
import os
import sys
import time

from PIL import Image, ImageChops

import regress as R

OUT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "docs", "images"))
SHOT = '''return fx {
    def root = window("%s").scene.root
    root.applyCss(); root.layout()
    def node = %s
    def p = new javafx.scene.SnapshotParameters()
    p.transform = javafx.scene.transform.Transform.scale(1.5, 1.5)
    p.fill = javafx.scene.paint.Color.web("#f4f4f4")
    %s
    def im = node.snapshot(p, null)
    javax.imageio.ImageIO.write(javafx.embed.swing.SwingFXUtils.fromFXImage(im, null), "png", new File("%s"))
    (int) im.width + "x" + (int) im.height
}'''
PANES = 'root.lookupAll(".titled-pane")'


def shot(q, name, node, setup=""):
    print(name, q.groovy(SHOT % (R.DIALOG, node, setup, os.path.join(OUT, name)))[0])


def trim(names):
    """Cut the empty space below the settings, by the same amount in every picture."""
    paths = [os.path.join(OUT, n) for n in names]
    ims = [Image.open(p).convert("RGB") for p in paths]
    end = max(ImageChops.difference(i, Image.new("RGB", i.size, i.getpixel((1, 1)))).getbbox()[3] for i in ims) + 12
    for p, i in zip(paths, ims):
        i.crop((0, 0, i.width, min(end, i.height))).save(p, optimize=True)


def main():
    q = R.Mcp(int(os.environ.get("MCP_PORT", "51516")))
    q.connect()
    R.close_dialogs(q)
    q.groovy('''qupath.getImageData()?.setChanged(false)
def d = new qupath.lib.images.ImageData(qupath.lib.images.servers.ImageServers.buildServer(new File("%s").toURI()))
def s = d.getServer()
def roi = qupath.lib.roi.ROIs.createRectangleROI(0, 0, s.width, s.height, qupath.lib.regions.ImagePlane.getDefaultPlane())
def a = qupath.lib.objects.PathObjects.createAnnotationObject(roi)
fx { qupath.setProject(null); qupath.getViewer().setImageData(d); d.hierarchy.addObject(a); d.hierarchy.selectionModel.setSelectedObject(a) }
return 1''' % os.path.abspath(sys.argv[1]))
    time.sleep(2)
    R.open_dialog(q)
    R.set_controls(q, [("set", "Downsample", 1), ("set", "Background threshold", 20), ("set", "Min fiber length (px)", 30)])
    for name, tracer in (("fire", [R.FIRE[0]]), ("centerline", R.CENTERLINE), ("flow", R.FLOW)):
        R.set_controls(q, tracer)
        time.sleep(1)
        grid = PANES + '.find { it.text.contains("Fiber detection") }.content.lookupAll(".label").find { it.text == "Tracer" }.parent.parent'
        shot(q, f"settings-{name}.png", grid)
    trim([f"settings-{t}.png" for t in ("fire", "flow", "centerline")])
    q.groovy('''fx { window("%s").scene.root.lookupAll(".choice-box").find { "Whole region" in it.items*.toString()*.take(12) }?.with {
    it.value = it.items.find { i -> i.startsWith("Whole region") } } }; return 1''' % R.DIALOG)
    q.call("qupath_click", text="Preview fibers  \u25b6", window=R.DIALOG)
    time.sleep(15)
    q.groovy('''fx { window("%s").scene.root.lookupAll(".titled-pane").each {
    it.animated = false; it.expanded = it.text.contains("Thresholding") || it.text.contains("Fiber detection") } }
return 1''' % R.DIALOG)
    time.sleep(1)
    shot(q, "trace-fibers-window.png", 'root.lookupAll(".scroll-pane").findAll { it.content != null }.max { it.height * it.width }.content')
    q.groovy('''fx { window("%s").scene.root.lookupAll(".button").findAll { it.text == "Show tile in viewer" }[-1].fire() }
return 1''' % R.DIALOG)
    time.sleep(12)
    # The image fills the viewer; the annotation, which has the color of the fibers, is hidden.
    print("tile-mask-and-fibers.png", q.groovy('''def v = qupath.getViewer()
fx { v.imageData.hierarchy.selectionModel.clearSelection(); v.overlayOptions.showAnnotations = false
    v.imageDisplay.availableChannels().each { v.imageDisplay.setMinMaxDisplay(it, 0f, 100f) }
    v.downsampleFactor = 0.5; v.setCenterPixelLocation(v.serverWidth / 2, v.serverHeight / 2); v.repaintEntireImage() }
sleep 1500
return fx { try {
    def im = javafx.embed.swing.SwingFXUtils.fromFXImage(v.view.snapshot(null, null), null)
    int w = v.serverWidth * 2, h = v.serverHeight * 2
    def cut = im.getSubimage(((im.width - w) / 2) as int, ((im.height - h) / 2) as int, w, h)
    javax.imageio.ImageIO.write(cut, "png", new File("%s")); w + "x" + h
} finally { v.overlayOptions.showAnnotations = true } }''' % os.path.join(OUT, "tile-mask-and-fibers.png"))[0])
    window = os.path.join(OUT, "trace-fibers-window.png")
    Image.open(window).convert("RGB").quantize(256, dither=0).save(window, optimize=True)
    R.close_dialogs(q)


if __name__ == "__main__":
    main()
