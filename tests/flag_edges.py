"""Mobile Chromium regression for the real map editor (no user data required).

Run: CHROMIUM=/path/to/chromium python tests/flag_edges.py
Requires Playwright and Pillow. The generated synthetic map stays in memory.
"""
from io import BytesIO
from pathlib import Path
import math
import os
import time

from PIL import Image, ImageDraw
from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parents[1]
def wait_for(page,expression,timeout=10):
    until=time.monotonic()+timeout
    while time.monotonic()<until:
        try:
            if page.evaluate(expression):return
        except Exception as exc:
            if "Execution context was destroyed" not in str(exc):raise
        time.sleep(.05)
    raise AssertionError("Timed out: "+expression)

buf = BytesIO()
im = Image.new("RGB", (1000, 1000), "#8ca478")
d = ImageDraw.Draw(im)
for i in range(0, 1000, 100):
    d.line((i, 0, i, 1000), fill="#a4bd94", width=4)
    d.line((0, i, 1000, i), fill="#a4bd94", width=4)
im.save(buf, "JPEG")


def tick(page):
    # Wait for the coalesced animation-frame rendering and layout observer.
    page.evaluate("new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")


def check_edges(page, expected=None):
    results = page.evaluate("""
    () => {
      const r=view.getBoundingClientRect(), f=flagFrame(r);
      return {
        count: [...document.querySelectorAll('.edge-flag')].reduce((n,c)=>n+Number(c.querySelector('.edge-count')?.textContent||1),0),
        usable: f,
        regions: [...document.querySelectorAll('#zbtns, #toast')].filter(e=>e.getClientRects().length).map(e=>e.getBoundingClientRect().toJSON()),
        edges: [...document.querySelectorAll('.edge-flag')].map(c=>({
          rect:c.getBoundingClientRect().toJSON(),
          box:chipBox(parseFloat(c.style.left),parseFloat(c.style.top)),
          point:flagPoint(c.flag), angle:parseFloat(c.style.getPropertyValue('--direction')),
          x:parseFloat(c.style.left), y:parseFloat(c.style.top),
          count:Number(c.querySelector('.edge-count')?.textContent||1)
        })),
        view:r.toJSON()
      };
    }
    """)
    if expected is not None:
        assert results["count"] == expected, results
    r, f = results["view"], results["usable"]
    for i, e in enumerate(results["edges"]):
        b = e["rect"]
        assert b["left"] >= r["left"] and b["right"] <= r["left"] + f["right"] + .01
        assert b["top"] >= r["top"] and b["bottom"] <= r["top"] + f["bottom"] + .01
        for o in results["regions"]:
            assert b["right"] <= o["left"] or b["left"] >= o["right"] or b["bottom"] <= o["top"] or b["top"] >= o["bottom"], (b, o)
        for other in results["edges"][i+1:]:
            a, z = e["box"], other["box"]
            assert a["right"]<=z["left"] or a["left"]>=z["right"] or a["bottom"]<=z["top"] or a["top"]>=z["bottom"]
        angle = math.atan2(e["point"]["y"] - e["y"], e["point"]["x"] - e["x"])
        assert abs(math.remainder(angle - e["angle"],2*math.pi)) < 1e-5, (angle, e["angle"])
    return results


def test(page):
    errors = []
    page.on("pageerror", lambda e: errors.append(str(e)))
    page.goto((ROOT / "index.html").as_uri())
    page.locator("#file").set_input_files({"name":"test.jpg","mimeType":"image/jpeg","buffer":buf.getvalue()})
    wait_for(page,"state.W===1000 && state.H===1000")
    page.locator("#mPlan").tap()
    stage = page.locator("#stage").bounding_box()
    coords = [(0.12,0.12),(0.5,0.12),(0.86,0.12),(0.12,0.5),(0.86,0.5),
              (0.12,0.86),(0.5,0.86),(0.86,0.86),(0.5,0.5)]
    for x,y in coords:
        page.touchscreen.tap(stage["x"]+x*stage["width"],stage["y"]+y*stage["height"])
    assert page.evaluate("state.flags.length") == 9, page.evaluate("state.flags")
    tick(page)
    check_edges(page, 0)

    # Another date's flag is not displayed on the original date.
    page.locator("#dNext").tap()
    page.touchscreen.tap(stage["x"]+.38*stage["width"],stage["y"]+.42*stage["height"])
    assert page.evaluate("dailyFlags().length") == 1
    page.locator("#dPrev").tap()
    assert page.evaluate("dailyFlags().length") == 9

    # Zoom the original marker set from the real controls.
    for _ in range(5): page.locator("#zIn").tap()
    tick(page)
    zoomed = check_edges(page,8)
    assert len(zoomed["edges"]) >= 4
    before = page.evaluate("JSON.stringify(state.flags)")
    # Click/tap edge navigation. It must not place/delete a flag or change scale.
    target = page.locator(".edge-flag").first
    flag = target.evaluate("e => ({...e.flag})")
    current_scale = page.evaluate("T.s")
    target.tap()
    tick(page)
    assert page.evaluate("JSON.stringify(state.flags)") == before
    assert page.evaluate("T.s") == current_scale
    assert page.evaluate("""f=>{
      const mark=[...document.querySelectorAll('.day-flag')].find(e=>e.flag.x===f.x&&e.flag.y===f.y);
      const b=mark.getBoundingClientRect(),r=view.getBoundingClientRect();
      return b.left>=r.left && b.right<=r.right && b.top>=r.top && b.bottom<=r.bottom;
    }""",flag)
    check_edges(page)

    # Bottom sheet shrinks the visible map; no hint hides beneath it.
    page.locator("#mGroup").tap()
    tick(page)
    assert page.locator("#groupPanel").is_visible()
    check_edges(page)
    page.locator("#mPlan").tap()
    page.locator("#zFit").tap()
    tick(page)
    check_edges(page, 0)

    # In a drag gesture on the map, the indicators move with the view.
    r=page.locator("#view").bounding_box()
    client=page.context.new_cdp_session(page)
    a={"x":r["x"]+r["width"]*.42,"y":r["y"]+r["height"]*.4}
    client.send("Input.dispatchTouchEvent",{"type":"touchStart","touchPoints":[a]})
    for dx in (20, 90, 180, 250):
        client.send("Input.dispatchTouchEvent",{"type":"touchMove","touchPoints":[dict(x=a["x"]+dx,y=a["y"])]})
    client.send("Input.dispatchTouchEvent",{"type":"touchEnd","touchPoints":[]})
    tick(page)
    assert check_edges(page)["count"]>0
    assert page.evaluate("JSON.stringify(state.flags)") == before

    # Pinch, screen resize/orientation, and fit recover the overlay positions.
    page.locator("#zFit").tap()
    x,y=r["x"]+r["width"]/2,r["y"]+r["height"]/2
    pts=lambda dx:[{"x":x-dx,"y":y,"id":1},{"x":x+dx,"y":y,"id":2}]
    client.send("Input.dispatchTouchEvent",{"type":"touchStart","touchPoints":pts(30)})
    client.send("Input.dispatchTouchEvent",{"type":"touchMove","touchPoints":pts(140)})
    client.send("Input.dispatchTouchEvent",{"type":"touchEnd","touchPoints":[]})
    tick(page)
    assert check_edges(page)["count"]>0
    page.set_viewport_size({"width":844,"height":390})
    tick(page)
    check_edges(page)
    page.locator("#zFit").tap()
    tick(page)
    check_edges(page,0)
    page.set_viewport_size({"width":390,"height":844})
    tick(page)
    page.locator("#zFit").tap()
    tick(page)
    check_edges(page,0)

    # Ordinary flag editing, undo, redo and reload must remain unchanged.
    page.locator("#zFit").tap()
    page.locator(".day-flag").first.evaluate("e=>e.setAttribute('data-test-normal','1')")
    marker = page.locator("[data-test-normal='1']").bounding_box()
    page.touchscreen.tap(marker["x"]+marker["width"]/2, marker["y"]+marker["height"]/2)
    assert page.evaluate("dailyFlags().length") == 8
    page.locator("#undoBtn").tap()
    assert page.evaluate("dailyFlags().length") == 9
    page.locator("#redoBtn").tap()
    assert page.evaluate("dailyFlags().length") == 8
    page.reload()
    wait_for(page,"state.W===1000 && stage.style.display==='block'")
    tick(page)
    assert page.evaluate("dailyFlags().length") == 8
    # Dense flags loaded through the existing import flow cluster into count badges.
    fixture=page.evaluate("""()=>{
      const f=Object.assign({},state);
      f.flags=Array.from({length:10},(_,i)=>({date:iso(gnow()),x:.94,y:.486+i*.003}));
      return JSON.stringify(f);
    }""")
    page.on("dialog",lambda dialog:dialog.accept())
    page.locator("#importFile").set_input_files({"name":"dense.json","mimeType":"application/json","buffer":fixture.encode()})
    wait_for(page,"dailyFlags().length===10")
    tick(page)
    for _ in range(5):page.locator("#zIn").tap()
    tick(page)
    dense=check_edges(page,10)
    assert len(dense["edges"])<10 and any(c["count"]>1 for c in dense["edges"]), dense
    if os.environ.get("SCREENSHOT"):page.screenshot(path=os.environ["SCREENSHOT"])
    before=page.evaluate("JSON.stringify(state.flags)")
    page.locator(".edge-flag").first.tap()
    tick(page)
    assert page.evaluate("JSON.stringify(state.flags)")==before
    check_edges(page,0)
    assert not errors, errors
    print("PASS: real mobile controls, clustered flags, edge count, import;, 8 offscreen flags, arrow direction, nonoverlap, tap focus, date filter, bottom sheet, pan, pinch, resize, deletion, undo/redo and persistence")


with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.environ.get("CHROMIUM"),args=["--no-sandbox","--disable-dev-shm-usage"])
    context = browser.new_context(viewport={"width":390,"height":844},is_mobile=True,has_touch=True,device_scale_factor=2)
    page = context.new_page()
    test(page)
    browser.close()
