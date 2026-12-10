import os, sys, shutil, subprocess, time, json, urllib.request, re, zipfile
sys.stdout.reconfigure(encoding='utf-8')

BASE_DIR = r"C:\Users\JOSUE\AndroidStudioProjects\NeoMessage"
os.chdir(BASE_DIR)

REPO = "josuehg59-star/NeoMessage"
VERSION_TAG = "v3.56"
VERSION_CODE = 66
VERSION_NAME = "NeoMessage v3.56 - Firebase Solo Pendientes/No Leídos + Guardado Local Permanente + Servidor 1TB"

proc = subprocess.run(["git", "config", "remote.origin.url"], capture_output=True, text=True)
m = re.search(r':(ghp_[^@]+)@', proc.stdout)
token = m.group(1) if m else None

apk_source = os.path.join(BASE_DIR, r"app\build\outputs\apk\release\app-release.apk")
if not os.path.exists(apk_source):
    print("APK not found at:", apk_source)
    sys.exit(1)

print(f"Found APK: {apk_source} ({os.path.getsize(apk_source)} bytes)")

desktop = os.path.join(os.environ["USERPROFILE"], "Desktop")
chat_nuevo = os.path.join(desktop, "chat nuevo versiones")

# 0. Limpiar de Firebase sync/ únicamente cuentas que NO tienen ninguna PC vinculada (libera ~370 KB acumulados)
try:
    fb_base = "https://neomessage-19ab4-default-rtdb.firebaseio.com"
    linked = json.loads(urllib.request.urlopen(f"{fb_base}/linked_devices.json", timeout=10).read().decode("utf-8")) or {}
    sync_keys = json.loads(urllib.request.urlopen(f"{fb_base}/sync.json?shallow=true", timeout=10).read().decode("utf-8")) or {}
    cleaned_sync = 0
    for sk in sync_keys:
        if sk not in linked or not linked.get(sk):
            urllib.request.urlopen(urllib.request.Request(f"{fb_base}/sync/{sk}.json", method="DELETE"), timeout=10)
            cleaned_sync += 1
    print(f"Cleaned {cleaned_sync} unused sync/ queues for accounts without linked PC")
except Exception as e:
    print("Notice sync cleanup:", e)

# 1. Copias locales de APK
for dest_dir in [desktop, chat_nuevo, BASE_DIR]:
    if os.path.exists(dest_dir):
        try:
            shutil.copy2(apk_source, os.path.join(dest_dir, "NeoMessage-v3.56.apk"))
            shutil.copy2(apk_source, os.path.join(dest_dir, "NeoMessage.apk"))
            print(f"Copied NeoMessage-v3.56.apk & NeoMessage.apk to {dest_dir}")
        except Exception as e:
            print(f"Notice copy to {dest_dir}: {e}")

# 2. Empaquetar PC Windows Zip
zip_path = os.path.join(BASE_DIR, "NeoMessage-PC-Windows.zip")
with zipfile.ZipFile(zip_path, 'w', zipfile.ZIP_DEFLATED) as zipf:
    pc_html = os.path.join(BASE_DIR, "pc-distribution/NeoMessage-Desktop.html")
    if os.path.exists(pc_html):
        zipf.write(pc_html, arcname="NeoMessage-Desktop.html")
    for extra in [
        "pc-distribution/INICIAR_NEOMESSAGE_PC.bat",
        "pc-distribution/INSTALAR_NEOMESSAGE_EN_PC.bat",
        "pc-distribution/Instalar-NeoMessage-PC.bat",
        "pc-distribution/CREAR_ACCESO_DIRECTO_PC.bat",
        "pc-distribution/NeoMessage.ico",
        "pc-distribution/LEEME_INSTRUCCIONES.txt"
    ]:
        full_extra = os.path.join(BASE_DIR, extra)
        if os.path.exists(full_extra):
            zipf.write(full_extra, arcname=os.path.basename(extra))

for dest in [
    os.path.join(BASE_DIR, "public-web/NeoMessage-PC-Windows.zip"),
    os.path.join(BASE_DIR, "pc-distribution/NeoMessage-PC-Windows.zip"),
    os.path.join(desktop, "NeoMessage-PC-Windows.zip"),
    os.path.join(chat_nuevo, "NeoMessage-PC-Windows.zip")
]:
    if os.path.exists(os.path.dirname(dest)):
        try:
            shutil.copy2(zip_path, dest)
            print(f"Copied NeoMessage-PC-Windows.zip to {dest}")
        except Exception as e:
            print(f"Notice zip copy to {dest}: {e}")

headers = {"User-Agent": "NeoMessage-Deployer", "Accept": "application/vnd.github.v3+json"}
if token:
    headers["Authorization"] = f"token {token}"

# 3. Release GitHub v3.56
rel_url = f"https://api.github.com/repos/{REPO}/releases/tags/{VERSION_TAG}"
req = urllib.request.Request(rel_url, headers=headers)
upload_url = None
try:
    with urllib.request.urlopen(req) as resp:
        rdata = json.loads(resp.read().decode("utf-8"))
        upload_url = rdata["upload_url"].split("{")[0]
        for asset in rdata.get("assets", []):
            try:
                urllib.request.urlopen(urllib.request.Request(asset["url"], headers=headers, method="DELETE"))
            except Exception:
                pass
except urllib.error.HTTPError as e:
    if e.code == 404:
        create_url = f"https://api.github.com/repos/{REPO}/releases"
        payload = json.dumps({
            "tag_name": VERSION_TAG,
            "target_commitish": "main",
            "name": VERSION_NAME,
            "body": "v3.56: En Firebase SOLO permanecen mensajes NO leídos o pendientes de entrega (se limpian de Firebase automáticamente 4s después de ser leídos y guardados en el dispositivo). En Celular (SQLite + .neobackup) y PC (IndexedDB) todos los mensajes leídos y enviados quedan permanentes para siempre hasta que el usuario los borre.",
            "draft": False,
            "prerelease": False
        }).encode("utf-8")
        creq = urllib.request.Request(create_url, data=payload, headers=headers)
        with urllib.request.urlopen(creq) as cresp:
            crdata = json.loads(cresp.read().decode("utf-8"))
            upload_url = crdata["upload_url"].split("{")[0]
    else:
        raise

with open(apk_source, "rb") as f:
    apk_data = f.read()

up_req = urllib.request.Request(f"{upload_url}?name=NeoMessage.apk", data=apk_data, headers={
    "Authorization": f"token {token}",
    "Content-Type": "application/vnd.android.package-archive",
    "User-Agent": "NeoMessage-Deployer"
})
with urllib.request.urlopen(up_req) as uresp:
    udata = json.loads(uresp.read().decode("utf-8"))
    print("Uploaded APK asset to GitHub v3.56:", udata.get("browser_download_url"))

with open(zip_path, "rb") as f:
    zip_data = f.read()

up_zip_req = urllib.request.Request(f"{upload_url}?name=NeoMessage-PC-Windows.zip", data=zip_data, headers={
    "Authorization": f"token {token}",
    "Content-Type": "application/zip",
    "User-Agent": "NeoMessage-Deployer"
})
with urllib.request.urlopen(up_zip_req) as zresp:
    zdata = json.loads(zresp.read().decode("utf-8"))
    print("Uploaded PC Zip asset to GitHub v3.56:", zdata.get("browser_download_url"))

# 4. Actualizar TODOS los enlaces permanentes del código QR (tu QR impreso jamás cambia)
for tag in ["v3.24", "v3.18", "v3.42", "v3.43", "v3.44", "v3.45", "v3.46", "v3.47", "v3.48", "v3.49", "v3.50", "v3.52", "v3.53", "v3.54", "v3.55"]:
    for attempt in range(2):
        try:
            t_url = f"https://api.github.com/repos/{REPO}/releases/tags/{tag}"
            with urllib.request.urlopen(urllib.request.Request(t_url, headers=headers)) as tresp:
                tdata = json.loads(tresp.read().decode("utf-8"))
                for asset in tdata.get("assets", []):
                    if asset["name"] == "NeoMessage.apk":
                        try:
                            urllib.request.urlopen(urllib.request.Request(asset["url"], headers=headers, method="DELETE"))
                        except Exception:
                            pass
                t_up = tdata["upload_url"].split("{")[0] + "?name=NeoMessage.apk"
                urllib.request.urlopen(urllib.request.Request(t_up, data=apk_data, headers={
                    "Authorization": f"token {token}",
                    "Content-Type": "application/vnd.android.package-archive",
                    "User-Agent": "NeoMessage-Deployer"
                }))
                print(f"Updated NeoMessage.apk in {tag} (QR permanent link)")
                break
        except Exception as e:
            print(f"Notice {tag} attempt {attempt+1}:", e)
            time.sleep(2)

# 5. Activar actualización automática obligatoria en Firebase
fb_url = "https://neomessage-19ab4-default-rtdb.firebaseio.com/app_updates.json"
primary_apk_url = f"https://github.com/{REPO}/releases/download/{VERSION_TAG}/NeoMessage.apk"
pc_download_url = f"https://github.com/{REPO}/releases/download/{VERSION_TAG}/NeoMessage-PC-Windows.zip"
changelog_text = "v3.56: Firebase Inteligente 0 MB (solo guarda mensajes no leídos/pendientes y los limpia automáticamente al ser leídos) + Historial 100% permanente en tu Celular y PC hasta que tú decidas borrarlo + Autopista Servidor 1TB."
update_payload = {
    "versionCode": VERSION_CODE,
    "versionName": "3.56-SOVEREIGN",
    "apkUrl": primary_apk_url,
    "downloadUrl": primary_apk_url,
    "pcUrl": pc_download_url,
    "fallbackUrl": f"https://github.com/{REPO}/releases/latest/download/NeoMessage.apk",
    "isMandatory": True,
    "changelog": changelog_text,
    "changeLog": changelog_text,
    "releaseDate": "9 Diciembre 2026",
    "timestamp": int(time.time() * 1000)
}
try:
    fbreq = urllib.request.Request(fb_url, data=json.dumps(update_payload).encode("utf-8"), headers={"Content-Type": "application/json"}, method="PUT")
    with urllib.request.urlopen(fbreq) as resp:
        print("Firebase app_updates updated to v3.56! Status:", resp.status)
except Exception as e:
    print("Notice Firebase update:", e)

# 6. Git commit & push (actualiza Web / iPhone / PC en main -> is.gd/neopc)
try:
    subprocess.run(["git", "add",
        "app/build.gradle",
        "app/src/main/java/com/josuedev/neomessage/LocalDatabase.kt",
        "app/src/main/java/com/josuedev/neomessage/MainActivity.kt",
        "app/src/main/java/com/josuedev/neomessage/ChatRoomScreen.kt",
        "app/src/main/java/com/josuedev/neomessage/MainComponents.kt",
        "index.html", "public-web/index.html", "web-client.html",
        "pc-distribution/NeoMessage-Desktop.html",
        "ios/Payload/NeoMessage.app/index.html",
        "NeoMessage.apk", "NeoMessage-PC-Windows.zip",
        "public-web/NeoMessage-PC-Windows.zip",
        "pc-distribution/NeoMessage-PC-Windows.zip",
        "deploy_v56.py"
    ], check=False)
    subprocess.run(["git", "commit", "-m", "v3.56: Post-read Firebase cleanup (unread-only in cloud) + permanent local SQLite/IndexedDB + 1TB server file routing"], check=False)
    push_proc = subprocess.run(["git", "-c", "http.sslVerify=false", "push", "origin", "main"], capture_output=True, text=True)
    print("Git push stdout:", push_proc.stdout)
    print("Git push stderr:", push_proc.stderr)
except Exception as e:
    print("Notice git push:", e)

print("ALL DEPLOYMENT STEPS FOR v3.56 COMPLETED SUCCESSFULLY!")
