"""OfferGo route audit. From frontend run python ../scripts/workspace_audit.py OUTPUT_DIR.
Requires Python Playwright, Chrome, Pillow and a local vite preview on port 4217.
All API responses are isolated fixtures. No account or remote requests are used.
"""
from pathlib import Path
import sys, json, re, io
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright
from PIL import Image, ImageDraw

out = Path(sys.argv[1])
out.mkdir(exist_ok=True, parents=True)
base = 'http://127.0.0.1:4217'
routes = re.findall(r"path: '([^']+)',\s*(?:name: 'NotFound', )?component:", Path('src/router/index.ts').read_text('utf8'))
# Core brief breakpoints plus 390px for narrow-device/regression coverage.
widths = [1440,375,390,414,768,1024,1920]
audit = []
errors = []
job = dict(id=1,title='前端开发工程师',companyName='示例科技',location='上海',salary='15–25K',description='负责产品界面开发与交互体验优化。')

def fixture(route):
    url = urlparse(route.request.url)
    if url.netloc == '127.0.0.1:4217' and not url.path.startswith('/api'):
        return route.continue_()
    data = []
    if url.path.endswith('/jobs/1'):
        data = job
    elif url.path.endswith('/jobs'):
        data = dict(items=[job],total=1,totalElements=1)
    elif url.path.endswith('/meta'):
        data = dict(sources=[],industries=[],categories=[],platforms=[],locations=[],cities=[])
    elif 'rag/status' in url.path:
        data = dict(available=True)
    route.fulfill(json=dict(code=200,data=data),headers={'Access-Control-Allow-Origin':base})

measure = """() => {
 const main=document.querySelector('main'), tiny=[], spill=[], visible=e=>e.getClientRects().length&&getComputedStyle(e).visibility!=='hidden'
 for(const e of document.querySelectorAll('button,a[href],input,select,textarea,[role=button],[role=link],[role=tab],.el-select__wrapper,.el-upload')){
   if(!visible(e)||e.classList.contains('skip-main')||e.closest('.el-select__wrapper,.el-input-number,.el-input__wrapper')&&e.tagName==='INPUT')continue
   const r=e.getBoundingClientRect()
   if(r.width<47.99||r.height<47.99) tiny.push((e.classList[0]||e.tagName)+':'+Math.round(r.width)+'x'+Math.round(r.height))
 }
 for(const e of main.querySelectorAll('*')){
   if(!visible(e)) continue
   const r=e.getBoundingClientRect()
   if(r.right>innerWidth+1&&r.width>1) spill.push(e.classList[0]||e.tagName)
 }
 const titles=[...main.querySelectorAll('h1')].filter(visible)
 return {title:titles.map(e=>e.innerText).join(),count:titles.length,overflow:document.documentElement.scrollWidth-innerWidth,spill:[...new Set(spill)],tiny:[...new Set(tiny)],body:main.innerText.length,kind:main.firstElementChild?.className}
}"""
with sync_playwright() as pw:
    browser = pw.chromium.launch(channel='chrome')
    context = browser.new_context(service_workers='block', reduced_motion='reduce')
    context.route('**/*',fixture)
    page=context.new_page()
    page.on('pageerror',lambda e: errors.append([page.url,str(e)]))
    page.on('console',lambda m: errors.append([page.url,m.text[:180]]) if m.type=='error' and 'error]' in m.text else None)
    page.add_init_script("""if(!['/login','/forgot-password','/register','/oauth/github'].includes(location.pathname)){
      localStorage.setItem('token','fixture.'+btoa(JSON.stringify({exp:4102444800,role:'ROLE_ADMIN'}))+'.local')
      localStorage.setItem('username','林同学')
    }else{localStorage.clear()}""")
    boards = {1440:Image.new('RGB',(1500,7*264),'#aaa'),375:Image.new('RGB',(8*190,4*426),'#aaa')}
    for i,raw in enumerate(routes):
        path=raw.replace(':id','1').replace(':pathMatch(.*)*','missing')
        page.set_viewport_size(dict(width=1440,height=900))
        page.goto(base+path,wait_until='domcontentloaded')
        page.wait_for_selector('main > *',timeout=5000)
        page.wait_for_timeout(145)
        for w in widths:
            h=844 if w<500 else 900
            page.set_viewport_size(dict(width=w,height=h))
            page.wait_for_timeout(48)
            result=page.evaluate(measure)
            audit.append(dict(route=path,w=w,actual=urlparse(page.url).path,**result))
            if w in boards:
                png=page.screenshot(animations='disabled')
                img=Image.open(io.BytesIO(png))
                size,cols,dy=((374,234),4,264) if w==1440 else ((188,423),8,426)
                boards[w].paste(img.resize(size),(i%cols*(size[0]+1),i//cols*dy))
                if w==1440: ImageDraw.Draw(boards[w]).text((i%cols*375,i//4*dy+235),path,fill='black')
                if path in ['/','/interview','/login','/jobs','/applications','/resume']:
                    (out/((path.strip('/') or 'home')+str(w)+'.png')).write_bytes(png)
        print(path,result['title'],flush=True)
    browser.close()
    for w,img in boards.items(): img.save(out/f'board{w}.png')
(out/'audit.json').write_text(json.dumps(dict(results=audit,errors=errors),ensure_ascii=False,indent=2),'utf8')
