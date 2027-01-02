"""Exercise the real file UIs in an isolated Chromium profile, without a device or native Tauri."""
import argparse
import mimetypes
from pathlib import Path
from urllib.parse import unquote, urlsplit

from playwright.sync_api import expect, sync_playwright

ROOT = Path(__file__).resolve().parents[1] / "site" / "cast"
ORIGIN = "http://127.0.0.1"


def serve_local(route):
    url = urlsplit(route.request.url)
    if url.netloc != "127.0.0.1":
        return route.abort()
    file = (ROOT / unquote(url.path).lstrip("/")).resolve()
    if not file.is_relative_to(ROOT) or not file.is_file():
        return route.fulfill(status=404, body="")
    mime = "text/javascript" if file.suffix == ".js" else mimetypes.guess_type(file.name)[0]
    return route.fulfill(body=file.read_bytes(), content_type=mime or "application/octet-stream")


def verify_child(context):
    """Only stub the native window manager; load the shipped HTML, close binding and IPC bridge."""
    for action in ("button", "escape"):
        page = context.new_page()
        page.add_init_script("""window.calls=[];
            window.__TAURI__={core:{invoke:async (command)=>{window.calls.push(command);}}};""")
        page.goto(ORIGIN + "/device-files.html", wait_until="load")
        button = page.locator("#closeFileWindow")
        expect(button).to_be_visible()
        expect(page.locator("#upload")).to_be_disabled()
        if action == "button":
            button.click()
        else:
            page.evaluate("""const d=document.createElement('dialog');document.body.append(d);d.showModal();""")
            page.keyboard.press("Escape")
            expect(page.locator("dialog")).not_to_have_attribute("open", "")
            assert page.evaluate("calls.length") == 0
            page.keyboard.press("Escape")
        page.wait_for_function("calls.includes('close_current_window')")
        assert page.evaluate("calls") == ["close_current_window"], "must close child, not Cast transport"
        page.close()


def verify_main(context):
    """Keep browser-owned focus, input guard and production close handlers; mock only phone I/O."""
    page = context.new_page()
    page.goto(ORIGIN + "/index.html", wait_until="load")
    page.wait_for_selector("#fileManagerOverlay", state="attached")
    page.evaluate("""async () => {
        const {OpalFileBrowserController} = await import('/js/file_browser_controller.js');
        const {hasBlockingModalOpen} = await import('/js/input_mapper.js');
        const client = {list:async()=>({entries:[]})};
        window.fileSmoke = {client, route:{name:'Test phone',isOnline:()=>true,client}, blocked:hasBlockingModalOpen};
        const f = new OpalFileBrowserController({app:{showToast(){}},client});
        f.bindEvents(); window.fileSmoke.controller = f;
    }""")
    opener = page.locator("button[id]:visible:not(:disabled)").first
    opener.focus()
    initial_id = opener.get_attribute("id")
    assert not page.evaluate("fileSmoke.blocked()")
    for action in ("button", "escape"):
        page.evaluate("fileSmoke.controller.open('files','',fileSmoke.route)")
        dismiss = page.locator("#closeFileManagerBtn")
        expect(dismiss).to_be_visible()
        expect(dismiss).to_be_focused()
        assert page.evaluate("fileSmoke.blocked()")
        if action == "button":
            dismiss.click()
        else:
            page.keyboard.press("Escape")
        expect(page.locator("#fileManagerOverlay")).to_be_hidden()
        expect(page.locator("#" + initial_id)).to_be_focused()
        assert not page.evaluate("fileSmoke.blocked()")
        assert page.evaluate("fileSmoke.controller.client === fileSmoke.client")
    page.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--channel", help="Playwright browser channel, e.g. msedge")
    args = parser.parse_args()
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(channel=args.channel, headless=True)
        with browser.new_context(locale="en-US", viewport={"width": 1280, "height": 800}) as ctx:
            ctx.route("**/*", serve_local)
            verify_child(ctx)
            verify_main(ctx)
        print(f"PASS native child button/Escape, dialog precedence, main close/Escape, focus and input restoration (Chromium {browser.version}; native IPC and phone mocked)")
        browser.close()
