"""Real mobile browser test with a mock Java bridge; SAF system picker itself is native."""
import os
import time
from pathlib import Path
from playwright.sync_api import sync_playwright
ROOT=Path(__file__).resolve().parents[1]
def wait_for(page,expression,timeout=10):
    until=time.monotonic()+timeout
    while time.monotonic()<until:
        try:
            if page.evaluate(expression):return
        except Exception as exc:
            if "Execution context was destroyed" not in str(exc):raise
        time.sleep(.05)
    raise AssertionError("Timed out: "+expression)

MOCK=r"""
window.mock={configured:false,access:false,folder:'',automatic:false,busy:false,pending:false,lastName:'',lastTime:0,message:'',error:'',listError:'',revision:0,files:[],read:null,restores:0,alerts:[]};
window.prompt=(message)=>{if(message==='zoning-choose-folder'){Object.assign(mock,{configured:true,access:true,folder:'Documents/Zoning',revision:mock.revision+1});}return '';};
window.alert=msg=>mock.alerts.push(msg);
window.confirm=()=>true;
window.ZoningBackups={
 map:()=>JSON.stringify({img:null,W:0,H:0,zones:[],flags:[]}),
 saveMap:()=>true,daily:()=>true,automatic:()=>false,automaticEnabled:()=>true,list:()=>'[]',
 externalStatus:()=>JSON.stringify(mock), externalList:()=>JSON.stringify(mock.files), externalRefresh:()=>{},
 externalWrite:()=>{mock.busy=true;mock.message='Запись…';mock.revision++;return true;},
 externalAutomatic:v=>{mock.automatic=v;mock.revision++;return true;},
 externalRead:id=>mock.read,
 restoreLegacy:text=>{mock.restores++;return false;},
 inspect:()=>null
};
"""
with sync_playwright() as pw:
    browser=pw.chromium.launch(executable_path=os.environ.get("CHROMIUM"),args=["--no-sandbox","--disable-dev-shm-usage"])
    ctx=browser.new_context(viewport={"width":390,"height":844},is_mobile=True,has_touch=True)
    ctx.add_init_script(MOCK)
    ctx.route("https://zoning.local/**",lambda route:route.fulfill(path=str(ROOT/("index.html" if "/index.html" in route.request.url else "vendor/polygon-clipping.js")),content_type="text/html" if "/index.html" in route.request.url else "application/javascript"))
    page=ctx.new_page();errors=[];page.on("pageerror",lambda e:errors.append(str(e)))
    page.goto("https://zoning.local/index.html")
    assert "не настроены" in page.locator("#backupGuard").inner_text()
    page.locator("#backupGuard").tap()
    assert "не настроены" in page.locator("#externalFolder").inner_text()
    assert page.locator("#writeExternal").is_disabled()
    page.locator("#chooseExternal").tap()
    wait_for(page,"!document.getElementById('writeExternal').disabled")
    assert "Documents/Zoning" in page.locator("#externalFolder").inner_text()
    page.locator("#writeExternal").tap()
    assert "Подтверждённых" in page.locator("#externalLast").inner_text()
    assert "Выполняется" in page.locator("#externalPending").inner_text()
    page.evaluate("""Object.assign(mock,{busy:false,lastName:'Zoning-2027-01-01-auto.json',lastTime:Date.now(),message:'Записано и проверено',revision:mock.revision+1,files:[{id:'one',name:'Zoning-2027-01-01-auto.json',date:Date.now()}]})""")
    wait_for(page,"document.getElementById('externalLast').textContent.includes('Zoning-2027')")
    assert "Записано и проверено" in page.locator("#externalPending").inner_text()
    assert "Последняя внешняя копия" in page.locator("#backupGuard").inner_text()
    page.locator("#externalAuto").check()
    assert page.evaluate("mock.automatic")
    page.evaluate("mock.read='{broken';mock.revision++;")
    page.locator("#externalList button").tap()
    wait_for(page,"mock.alerts.length>0")
    assert page.evaluate("mock.restores")==0
    page.evaluate("""mock.read=JSON.stringify({zones:[],img:'data:image/png;base64,AAAA'});mock.alerts=[];""")
    page.locator("#externalList button").tap()
    wait_for(page,"mock.alerts.length>0")
    assert "Фото" in page.evaluate("mock.alerts[0]")
    assert page.evaluate("mock.restores")==0
    page.evaluate("mock.read=JSON.stringify({zones:[],flags:[]});mock.alerts=[];")
    page.locator("#externalList button").tap()
    wait_for(page,"mock.restores===1")
    assert page.evaluate("mock.alerts[0]").startswith("Не удалось восстановить")
    page.evaluate("""Object.assign(mock,{access:false,error:'Доступ потерян',revision:mock.revision+1})""")
    wait_for(page,"document.getElementById('writeExternal').disabled")
    assert "недоступна" in page.locator("#externalFolder").inner_text()
    assert "Доступ потерян" in page.locator("#externalError").inner_text()
    assert not errors,errors
    print("PASS: mobile visible loss warning, folder choice, write pending vs verified, file name/date, auto toggle, corrupt JSON/photo never restored, failed restore, revoked access")
    browser.close()
