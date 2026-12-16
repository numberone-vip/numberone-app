import copy, getpass, json, sys, urllib.request

BASE = "https://" + "n8n-numberone" + ".duckdns.org/api/v1"
APP = "https://" + "numberone-app" + ".duckdns.org"
TG_CREATE = "https://" + "api." + "telegra.ph" + "/createAccount?short_name=NumberOne&author_name=Number%20One"
TG_PAGE = "https://" + "api." + "telegra.ph" + "/createPage"
WA_URL = "http://" + "172.17.0.1:3000" + "/api/sendText"

K = getpass.getpass("أدخل N8N API Key: ").strip()
TG_TOKEN = json.loads(urllib.request.urlopen(TG_CREATE).read().decode())["result"]["access_token"]
print("[ok] تم توليد مفتاح Telegraph جديد:", TG_TOKEN[:10] + "...")

def api(m, p, d=None):
    req = urllib.request.Request(BASE + p, data=None if d is None else json.dumps(d).encode(), method=m, headers={"X-N8N-API-KEY": K, "Content-Type": "application/json"})
    raw = urllib.request.urlopen(req, timeout=60).read().decode()
    return json.loads(raw) if raw else {}

old = api("GET", "/workflows/HUtL3rJdAzBsW4z5")
gc = copy.deepcopy(next(n["credentials"] for n in old["nodes"] if "Gemini" in n["type"]))
tc = copy.deepcopy(next(n["credentials"] for n in old["nodes"] if n["type"] == "n8n-nodes-base.telegram"))
fb = next(n for n in old["nodes"] if "فيسبوك" in n["name"])
fbu = fb["parameters"]["url"]
fbt = fb["parameters"]["queryParameters"]["parameters"][0]["value"]
wf = {
    "name": "Number One - كاتب المقالات SEO",
    "settings": {"executionOrder": "v1"},
    "nodes": [
        {"id": "1", "name": "كل 24 ساعة", "type": "n8n-nodes-base.scheduleTrigger", "typeVersion": 1.2, "position": list((300, 300)), "parameters": {"rule": {"interval": [{"field": "hours", "hoursInterval": 24}]}}},
        {"id": "2", "name": "موضوع SEO", "type": "n8n-nodes-base.code", "typeVersion": 2, "position": list((300, 300)), "parameters": {"jsCode": f'const t=["شحن شام كاش مقابل USDT بأمان في سوريا","الحصول على رقم أمريكي دائم للمكالمات والرسائل","تفعيل واتساب وتيليجرام بأرقام فورية","شرائح eSIM للسفر بدون تجوال","بروكسيات IPv4 و ISP لحماية الحسابات"];return[{{json:{{topic:t[Math.floor(Math.random()*t.length)],app:"{APP}"}}}}];'}},
        {"id": "3", "name": "كاتب المقالات", "type": "@n8n/n8n-nodes-langchain.agent", "typeVersion": 1.7, "executeOnce": True, "position": list((300, 300)), "parameters": {"promptType": "define", "text": '=اكتب مقال SEO عربي شامل (6 فقرات) لمنصة Number One ({{ $json.app }}) حول: {{ $json.topic }}. أرجع JSON فقط بدون markdown: {"title":"العنوان","paragraphs":["فقرة 1","فقرة 2"]}'}},
        {"id": "4", "name": "Gemini SEO", "type": "@n8n/n8n-nodes-langchain.lmChatGoogleGemini", "typeVersion": 1, "credentials": gc, "position": list((300, 300)), "parameters": {"modelName": "models/gemini-2.5-flash"}},
        {"id": "5", "name": "تنسيق المقال", "type": "n8n-nodes-base.code", "typeVersion": 2, "position": list((300, 300)), "parameters": {"jsCode": f'const raw=$input.first().json.text||$input.first().json.output;const d=JSON.parse(raw.replace(/```json|```/g,"").trim());const c=d.paragraphs.map(p=>({{tag:"p",children:[p]}}));c.push({{tag:"p",children:[{{tag:"a",attrs:{{href:"{APP}"}},children:["🚀 اضغط هنا للدخول إلى منصة Number One"]}}]}});return[{{json:{{title:d.title,content:JSON.stringify(c),sum:d.paragraphs[0]}}}}];'}},
        {"id": "6", "name": "نشر Telegraph", "type": "n8n-nodes-base.httpRequest", "typeVersion": 4.2, "executeOnce": True, "position": list((300, 300)), "parameters": {"method": "POST", "url": TG_PAGE, "sendBody": True, "bodyParameters": {"parameters": [{"name": "access_token", "value": TG_TOKEN}, {"name": "title", "value": "={{ $json.title }}"}, {"name": "author_name", "value": "Number One"}, {"name": "content", "value": "={{ $json.content }}"}]}}},
        {"id": "7", "name": "موافقة المقال", "type": "n8n-nodes-base.telegram", "typeVersion": 1.2, "executeOnce": True, "credentials": tc, "position": list((300, 300)), "parameters": {"operation": "sendAndWait", "chatId": "8775522025", "message": '=📰 مقال SEO جديد:\n{{ $("تنسيق المقال").item.json.title }}\n\n🔗 الرابط:\n{{ $json.result.url }}', "responseType": "approval", "approvalOptions": {"values": {"approvalType": "double", "approveLabel": "نشر ✅", "disapproveLabel": "تجاهل ❌"}}, "options": {"appendAttribution": False}}},
        {"id": "8", "name": "If", "type": "n8n-nodes-base.if", "typeVersion": 2, "position": list((300, 300)), "parameters": {"conditions": {"options": {"typeValidation": "loose"}, "conditions": [{"id": "1", "leftValue": "={{ $json.data.approved }}", "rightValue": True, "operator": {"type": "boolean", "operation": "equals"}}], "combinator": "and"}}},
        {"id": "9", "name": "تيليجرام", "type": "n8n-nodes-base.telegram", "typeVersion": 1.2, "executeOnce": True, "credentials": tc, "position": list((300, 300)), "parameters": {"chatId": "@FastDigital_Sy", "text": '=📰 {{ $("تنسيق المقال").item.json.title }}\n\n{{ $("تنسيق المقال").item.json.sum }}\n\n📖 اقرأ المقال كاملاً:\n{{ $("نشر Telegraph").item.json.result.url }}', "additionalFields": {"appendAttribution": False}}},
        {"id": "10", "name": "واتساب", "type": "n8n-nodes-base.httpRequest", "typeVersion": 4.2, "executeOnce": True, "position": list((300, 300)), "parameters": {"method": "POST", "url": WA_URL, "sendHeaders": True, "headerParameters": {"parameters": [{"name": "X-Api-Key", "value": "9c7fa56998d2451f84350f580ddf6a3a"}]}, "sendBody": True, "contentType": "json", "specifyBody": "json", "jsonBody": '={{ { "session": "default", "chatId": "13343908826@c.us", "text": "📰 " + $("تنسيق المقال").item.json.title + "\\n\\n📖 اقرأ المقال:\\n" + $("نشر Telegraph").item.json.result.url } }}'}},
        {"id": "11", "name": "فيسبوك", "type": "n8n-nodes-base.httpRequest", "typeVersion": 4.2, "executeOnce": True, "position": list((300, 300)), "parameters": {"method": "POST", "url": fbu, "sendQuery": True, "queryParameters": {"parameters": [{"name": "access_token", "value": fbt}]}, "sendBody": True, "bodyParameters": {"parameters": [{"name": "message", "value": '=📰 {{ $("تنسيق المقال").item.json.title }}\n\n{{ $("تنسيق المقال").item.json.sum }}\n\n📖 اقرأ المقال كاملاً:\n{{ $("نشر Telegraph").item.json.result.url }}'}]}}}
    ],
    "connections": {
        "كل 24 ساعة": {"main": [[{"node": "موضوع SEO", "type": "main", "index": 0}]]},
        "موضوع SEO": {"main": [[{"node": "كاتب المقالات", "type": "main", "index": 0}]]},
        "Gemini SEO": {"ai_languageModel": [[{"node": "كاتب المقالات", "type": "main", "index": 0}]]},
        "كاتب المقالات": {"main": [[{"node": "تنسيق المقال", "type": "main", "index": 0}]]},
        "تنسيق المقال": {"main": [[{"node": "نشر Telegraph", "type": "main", "index": 0}]]},
        "نشر Telegraph": {"main": [[{"node": "موافقة المقال", "type": "main", "index": 0}]]},
        "موافقة المقال": {"main": [[{"node": "If", "type": "main", "index": 0}]]},
        "If": {"main": [[{"node": "تيليجرام", "type": "main", "index": 0}, {"node": "واتساب", "type": "main", "index": 0}, {"node": "فيسبوك", "type": "main", "index": 0}]]}
    }
}

c = api("POST", "/workflows", wf)
api("POST", "/workflows/" + c["id"] + "/activate")
print("\n✅ تم إنشاء وتفعيل مسار المقالات SEO بنجاح! ID:", c["id"])
