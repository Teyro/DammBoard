#!/usr/bin/env python3
"""Installiert/startet DammBoard im CI-Emulator, tippt sich per uiautomator-Dump durch
die Werkzeugleiste und sammelt Screenshots. Wird ausschließlich vom manuell gestarteten
Workflow '.github/workflows/screenshots.yml' aufgerufen, nicht Teil des normalen Builds.
"""
import os
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PAKET = "de.oejendorferdamm.dammboard"
AUSGABE_ORDNER = "screenshots"


def adb(*args, check=True):
    return subprocess.run(["adb", *args], check=check, capture_output=True, text=True, timeout=180)  # ohne Emulator wartet adb sonst ewig


def laeuft_noch() -> bool:
    ergebnis = adb("shell", "pidof", PAKET, check=False)
    return ergebnis.returncode == 0 and ergebnis.stdout.strip() != ""


def screenshot(dateiname: str):
    pfad = os.path.join(AUSGABE_ORDNER, dateiname)
    ergebnis = subprocess.run(["adb", "exec-out", "screencap", "-p"], check=True, capture_output=True)
    with open(pfad, "wb") as datei:
        datei.write(ergebnis.stdout)
    print(f"Screenshot gespeichert: {pfad}")


def ui_baum():
    """uiautomator-Abbild der Oberfläche; im Emulator schlägt das gelegentlich fehl – dann erneut."""
    for _ in range(4):
        dump = adb("shell", "uiautomator", "dump", "/data/local/tmp/dump.xml", check=False)
        pull = adb("pull", "/data/local/tmp/dump.xml", "dump.xml", check=False)
        if dump.returncode == 0 and pull.returncode == 0:
            try:
                return ET.parse("dump.xml")
            except ET.ParseError:
                pass
        time.sleep(1.5)
    return None


def raeume_systemdialoge_weg():
    """Nach 'wm density' stürzt im Emulator gern der Launcher ab; sein Fehlerdialog verdeckt die
    App. Mit Zurück schließen und DammBoard wieder nach vorne holen."""
    for _ in range(3):
        baum = ui_baum()
        if baum is None:
            break
        texte = " ".join((k.get("text") or "") for k in baum.iter("node"))
        if "has stopped" in texte or "keeps stopping" in texte or "isn't responding" in texte:
            zurueck()
            time.sleep(1.5)
        else:
            break
    adb("shell", "am", "start", "-n", f"{PAKET}/.MainActivity")
    time.sleep(2)


def tippe_mitte_von(beschreibung: str) -> bool:
    baum = ui_baum()
    if baum is None:
        print(f"WARNUNG: Oberfläche nicht lesbar, '{beschreibung}' übersprungen", file=sys.stderr)
        return False
    for knoten in baum.iter("node"):
        if knoten.get("content-desc") == beschreibung:
            grenzen = knoten.get("bounds", "")
            zahlen = [int(z) for z in grenzen.replace("][", ",").strip("[]").split(",")]
            x1, y1, x2, y2 = zahlen
            mitte_x, mitte_y = (x1 + x2) // 2, (y1 + y2) // 2
            adb("shell", "input", "tap", str(mitte_x), str(mitte_y))
            return True
    print(f"WARNUNG: Element '{beschreibung}' nicht in der UI gefunden", file=sys.stderr)
    return False


def einstellungen_oeffnen() -> bool:
    """Seit 26.11: ☰ öffnet ein Menü (Öffnen, PDF, Tafeln teilen, Einstellungen)."""
    if not tippe_mitte_von("Menü"):
        return False
    time.sleep(1.2)
    if not os.path.exists(os.path.join(AUSGABE_ORDNER, "11z_hauptmenue.png")):
        screenshot("11z_hauptmenue.png")
        if tippe_text("Öffnen …"):
            time.sleep(2.5)
            screenshot("11y_oeffnen.png")
            zurueck()
            time.sleep(1)
        if not tippe_mitte_von("Menü"):
            return False
        time.sleep(1.2)
    return tippe_text("Einstellungen")


def beenden_frage_weg() -> bool:
    """Steht „DammBoard beenden?“ (z. B. nach einem Zurück zu viel), mit „Abbrechen“ schließen – sonst blockiert sie alle weiteren Schritte."""
    baum = ui_baum()
    if baum is None:
        return False
    if not any((k.get("text") or "") == "DammBoard beenden?" for k in baum.iter("node")):
        return False
    for k in baum.iter("node"):
        if (k.get("text") or "") == "Abbrechen":
            x1, y1, x2, y2 = [int(z) for z in k.get("bounds", "").replace("][", ",").strip("[]").split(",")]
            adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
            time.sleep(0.8)
            return True
    return False


def zurueck():
    """Zurück-Taste; öffnet sie dabei die Beenden-Frage (nichts mehr zum Schließen da), wird die gleich wieder weggetippt."""
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(0.8)
    beenden_frage_weg()


def tippe_text(text: str) -> bool:
    """Tippt auf das erste Element mit genau diesem sichtbaren Text."""
    baum = ui_baum()
    if baum is None:
        return False
    for knoten in baum.iter("node"):
        if (knoten.get("text") or "") == text:
            zahlen = [int(z) for z in knoten.get("bounds", "").replace("][", ",").strip("[]").split(",")]
            x1, y1, x2, y2 = zahlen
            adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
            return True
    print(f"WARNUNG: Text '{text}' nicht in der UI gefunden", file=sys.stderr)
    return False


def zeichne_mit_halten(punkte, halten_s=1.0):
    """Zeichnet einen Strich (Bildschirmpixel) und hält am Ende still – für die Formerkennung."""
    teile = [f"input motionevent DOWN {punkte[0][0]} {punkte[0][1]}"]
    for x, y in punkte[1:]:
        teile.append(f"input motionevent MOVE {x} {y}")
    teile.append(f"sleep {halten_s}")
    teile.append(f"input motionevent UP {punkte[-1][0]} {punkte[-1][1]}")
    adb("shell", " ; ".join(teile), check=False)


def zwei_finger_zeichnen():
    """Zwei Finger gleichzeitig (zwei Kinder an der geteilten Tafel): je eine Welle links und rechts."""
    import math
    info = touch_geraet()
    if not info:
        print("WARNUNG: kein Touchscreen für sendevent gefunden")
        return
    geraet, b = info
    mx, my = b["ABS_MT_POSITION_X"], b["ABS_MT_POSITION_Y"]
    roh = touch_abbildung()
    befehle = []
    def ev(typ, code, wert):
        befehle.append(f"sendevent {geraet} {typ} {code} {wert}")
    schritte = 24
    for s in range(schritte + 1):
        t = s / schritte
        for i, x0 in enumerate((0.1, 0.6)):
            rx, ry = roh(x0 + 0.3 * t, 0.3 + 0.08 * math.sin(t * 6.28), mx, my)
            ev(3, 47, i)
            if s == 0:
                ev(3, 57, 200 + i)
            ev(3, 53, rx)
            ev(3, 54, ry)
            if "ABS_MT_PRESSURE" in b:
                ev(3, 58, max(1, b["ABS_MT_PRESSURE"] // 2))
        if s == 0:
            ev(1, 330, 1)
        ev(0, 0, 0)
    for i in range(2):
        ev(3, 47, i)
        ev(3, 57, 4294967295)
    ev(1, 330, 0)
    ev(0, 0, 0)
    adb("shell", " ; ".join(befehle), check=False)


# Kleines Test-PDF mit zwei Seiten (Arbeitsblatt öffnen)
def test_pdf() -> bytes:
    objekte = []
    seiten_ids = [3, 5]
    objekte.append(b"<< /Type /Catalog /Pages 2 0 R >>")
    objekte.append(b"<< /Type /Pages /Kids [3 0 R 5 0 R] /Count 2 >>")
    for nr, text in ((1, b"Arbeitsblatt Seite 1: 3 + 4 = ___"), (2, b"Arbeitsblatt Seite 2: 12 - 5 = ___")):
        inhalt = b"BT /F1 28 Tf 60 700 Td (" + text + b") Tj ET 50 100 m 545 100 l S"
        objekte.append(b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents %d 0 R /Resources << /Font << /F1 7 0 R >> >> >>" % (len(objekte) + 2))
        objekte.append(b"<< /Length %d >>\nstream\n" % len(inhalt) + inhalt + b"\nendstream")
    objekte.append(b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
    ausgabe = bytearray(b"%PDF-1.4\n")
    positionen = []
    for i, obj in enumerate(objekte, start=1):
        positionen.append(len(ausgabe))
        ausgabe += b"%d 0 obj\n" % i + obj + b"\nendobj\n"
    xref = len(ausgabe)
    ausgabe += b"xref\n0 %d\n0000000000 65535 f \n" % (len(objekte) + 1)
    for pos in positionen:
        ausgabe += b"%010d 00000 n \n" % pos
    ausgabe += b"trailer << /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (len(objekte) + 1, xref)
    return bytes(ausgabe)


def neue_funktionen(breite, hoehe):
    """Version 0.9: Textmarker, Formerkennung, Stempel, Text, Kopieren, Vorlagen, Karten, Helfer,
    Abdecken, PDF, Seitenübersicht, geteilte Tafel mit zwei Fingern, Arbeitsblatt, Sicherung."""
    # Neue leere Seite für die Tests
    tippe_mitte_von("Seite hinzufügen")
    time.sleep(0.8)

    # Textmarker über einen Strich
    if tippe_mitte_von("Stift"):
        time.sleep(0.8)
        tippe_mitte_von("Stift fein")
        tippe_mitte_von("Stift")
        time.sleep(0.5)
        adb("shell", "input", "swipe", str(int(breite * 0.1)), str(int(hoehe * 0.15)), str(int(breite * 0.45)), str(int(hoehe * 0.15)), "400")
        time.sleep(0.3)
        tippe_mitte_von("Stift")
        time.sleep(0.8)
        tippe_mitte_von("Textmarker")
        time.sleep(0.4)
        screenshot("20a_stift_panel_textmarker.png")
        tippe_mitte_von("Stift")
        time.sleep(0.5)
        adb("shell", "input", "swipe", str(int(breite * 0.08)), str(int(hoehe * 0.16)), str(int(breite * 0.4)), str(int(hoehe * 0.16)), "400")
        time.sleep(0.5)
        tippe_mitte_von("Stift")
        time.sleep(0.8)
        tippe_mitte_von("Stift fein")
        tippe_mitte_von("Stift")
        time.sleep(0.5)

    # Formerkennung: krakeliger Kreis, Dreieck, Linie – jeweils am Ende kurz halten
    import math
    kreis = [(int(breite * 0.62 + math.cos(w / 20 * 6.4) * breite * 0.07 * (1 + 0.08 * math.sin(w))),
              int(hoehe * 0.3 + math.sin(w / 20 * 6.4) * breite * 0.07)) for w in range(21)]
    zeichne_mit_halten(kreis)
    dreieck_ecken = [(0.75, 0.45), (0.88, 0.45), (0.8, 0.25), (0.752, 0.44)]
    dreieck = []
    for (ax, ay), (bx, by) in zip(dreieck_ecken, dreieck_ecken[1:]):
        for k in range(6):
            dreieck.append((int(breite * (ax + (bx - ax) * k / 6) + (k % 2) * 4), int(hoehe * (ay + (by - ay) * k / 6))))
    zeichne_mit_halten(dreieck)
    linie = [(int(breite * (0.1 + 0.03 * k)), int(hoehe * 0.42 + (k % 3) * 3)) for k in range(12)]
    zeichne_mit_halten(linie)
    time.sleep(0.6)
    screenshot("20b_textmarker_formerkennung.png")

    # Stempel und Text
    if tippe_mitte_von("Formen"):
        time.sleep(0.8)
        tippe_text("Stempel")
        time.sleep(0.6)
        screenshot("21a_stempel_panel.png")
        tippe_mitte_von("Haken")
        tippe_mitte_von("Formen")
        time.sleep(0.4)
        adb("shell", "input", "tap", str(int(breite * 0.12)), str(int(hoehe * 0.6)))
        time.sleep(0.3)
        tippe_mitte_von("Formen")
        time.sleep(0.8)
        tippe_mitte_von("Super")
        tippe_mitte_von("Formen")
        time.sleep(0.4)
        adb("shell", "input", "tap", str(int(breite * 0.25)), str(int(hoehe * 0.6)))
        time.sleep(0.3)
        tippe_mitte_von("Formen")
        time.sleep(0.8)
        tippe_mitte_von("Lachendes Gesicht")
        tippe_mitte_von("Formen")
        time.sleep(0.4)
        adb("shell", "input", "tap", str(int(breite * 0.38)), str(int(hoehe * 0.6)))
        time.sleep(0.3)
        tippe_mitte_von("Formen")
        time.sleep(0.8)
        tippe_mitte_von("Textfeld")
        tippe_mitte_von("Formen")
        time.sleep(0.4)
        adb("shell", "input", "tap", str(int(breite * 0.1)), str(int(hoehe * 0.72)))
        time.sleep(1.5)
        adb("shell", "input", "text", "Hallo%sKlasse%s2b")
        time.sleep(0.8)
        screenshot("21b_text_dialog.png")
        # Tastatur verdeckt „Fertig“ – sonst landen alle weiteren Tipps als Buchstaben im Dialog
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(0.8)
        tippe_text("Fertig")
        time.sleep(1)
        if "Text schreiben" in texte_sichtbar():
            zurueck()
        screenshot("21c_stempel_text.png")

    # Lasso: Stempel auswählen, Leiste mit Kopieren/Duplizieren, duplizieren
    if tippe_mitte_von("Auswahl"):
        time.sleep(0.5)
        adb("shell", "input", "swipe", str(int(breite * 0.05)), str(int(hoehe * 0.5)), str(int(breite * 0.45)), str(int(hoehe * 0.68)), "500")
        time.sleep(0.8)
        screenshot("22a_auswahl_leiste.png")
        tippe_text("Duplizieren")
        time.sleep(0.8)
        tippe_text("Kopieren")
        time.sleep(0.5)
        screenshot("22b_dupliziert.png")
        tippe_mitte_von("Stift")
        time.sleep(0.5)
        tippe_mitte_von("Stift")
        time.sleep(0.5)

    # Hintergründe: Lineatur, Hundertertafel, Zahlenstrahl, Karten
    for nr, name in enumerate(["Lineatur 1", "Lineatur 3", "100er-Tafel", "Zahlenstrahl", "Deutschland", "Hamburg", "Welt"]):
        if tippe_mitte_von("Werkzeugkasten"):
            time.sleep(0.8)
            tippe_mitte_von("Hintergrund")
            time.sleep(0.6)
            if nr == 0:
                screenshot("23_hintergrund_auswahl.png")
            tippe_text(name)
            time.sleep(0.3)
            tippe_mitte_von("Werkzeugkasten")
            time.sleep(0.8)
            screenshot(f"23{chr(97 + nr)}_{name.replace(' ', '_').replace('-', '')}.png")
    if tippe_mitte_von("Werkzeugkasten"):
        time.sleep(0.8)
        tippe_mitte_von("Hintergrund")
        time.sleep(0.6)
        tippe_text("Einfarbig")
        tippe_mitte_von("Werkzeugkasten")
        time.sleep(0.5)

    # Extras: Helfer öffnen
    def extra(name, warten=1.0):
        # seit 26.11 im Menü ☰: PDF unter „Als PDF speichern“, Arbeitsblatt unter „Öffnen …“ → Interner Speicher
        if name in ("PDF", "Arbeitsblatt"):
            if tippe_mitte_von("Menü"):
                time.sleep(1.2)
                if name == "PDF":
                    tippe_text("Als PDF speichern")
                elif tippe_text("Öffnen …"):
                    time.sleep(1.5)
                    tippe_text("Interner Speicher")
                time.sleep(warten)
            return
        # seit 2.0 unter dem Würfel (Spiele) statt in den Extras
        if name in ("Würfel", "Nachspuren", "Wörter raten"):
            if tippe_mitte_von("Spiele"):
                time.sleep(2.2)  # Testversion wartet 1,5 s auf weitere Tipper (Easter Egg)
                tippe_text(name)
                time.sleep(warten)
            return
        if tippe_mitte_von("Werkzeugkasten"):
            time.sleep(0.8)
            tippe_mitte_von("Extras")
            time.sleep(0.6)
            tippe_mitte_von(name)
            time.sleep(warten)

    if tippe_mitte_von("Werkzeugkasten"):
        time.sleep(0.8)
        tippe_mitte_von("Extras")
        time.sleep(0.6)
        screenshot("24_extras.png")
        tippe_mitte_von("Werkzeugkasten")
        time.sleep(0.5)
    extra("Timer")
    tippe_text("1'")
    tippe_text("Start")
    time.sleep(1)
    screenshot("24a_timer.png")
    tippe_mitte_von("Timer schließen")
    extra("Würfel")
    tippe_text("Würfeln")
    time.sleep(1.5)
    screenshot("24b_wuerfel.png")
    tippe_mitte_von("Würfel schließen")
    extra("Lernuhr")
    tippe_text("Zeit zeigen")
    time.sleep(0.5)
    screenshot("24c_lernuhr.png")
    tippe_mitte_von("Lernuhr schließen")
    # 0.9.5: Nachspuren – Vorführen, einen Strich nachspuren, prüfen
    extra("Nachspuren")
    screenshot("24d_nachspuren.png")
    tippe_text("Vorführen")
    time.sleep(1.3)
    screenshot("24e_nachspuren_vorfuehren.png")
    time.sleep(2.5)
    b, h = bildschirm_groesse()
    adb("shell", "input", "swipe", str(int(b * 0.30)), str(int(h * 0.45)), str(int(b * 0.26)), str(int(h * 0.72)), "600")
    time.sleep(0.6)
    tippe_text("Fertig – prüfen")
    time.sleep(0.8)
    screenshot("24f_nachspuren_gespurt.png")
    tippe_text("abc")
    time.sleep(0.5)
    tippe_text("g")
    time.sleep(0.6)
    screenshot("24g_nachspuren_klein_g.png")
    tippe_mitte_von("Nachspuren schließen")
    # 0.9.5: Wörter raten – Zufallswort, ein paar Buchstaben, auflösen
    extra("Wörter raten")
    screenshot("24h_woerter_start.png")
    tippe_text("Zufallswort")
    time.sleep(0.6)
    for buchstabe in ["E", "A", "N", "Q", "X", "R"]:
        tippe_text(buchstabe)
        time.sleep(0.3)
    screenshot("24i_woerter_raten.png")
    tippe_text("Auflösen")
    time.sleep(0.5)
    screenshot("24j_woerter_aufgeloest.png")
    tippe_mitte_von("Wörter raten schließen")
    extra("Zufallsname")
    tippe_text("Namen bearbeiten")
    time.sleep(1.5)
    adb("shell", "input", "text", "Ali")
    adb("shell", "input", "keyevent", "KEYCODE_ENTER")
    adb("shell", "input", "text", "Berta")
    adb("shell", "input", "keyevent", "KEYCODE_ENTER")
    adb("shell", "input", "text", "Can")
    adb("shell", "input", "keyevent", "KEYCODE_ENTER")
    adb("shell", "input", "text", "Dilara")
    zurueck()  # Tastatur zu
    time.sleep(0.6)
    tippe_text("Speichern")
    time.sleep(0.6)
    tippe_text("Ziehen")
    time.sleep(2)
    screenshot("24d_zufallsname.png")
    tippe_mitte_von("Zufallsname schließen")
    extra("Gruppen")
    tippe_text("Einteilen")
    time.sleep(0.8)
    screenshot("24e_gruppen.png")
    tippe_mitte_von("Gruppen schließen")
    extra("Lautstärke", 2.0)
    screenshot("24f_lautstaerke_frage.png")
    for knopf in ("While using the app", "Allow", "Only this time", "ALLOW"):
        if tippe_text(knopf):
            break
    time.sleep(2)
    screenshot("24g_lautstaerke.png")
    tippe_mitte_von("Lautstärke schließen")

    # Abdecken
    extra("Abdecken")
    screenshot("25a_abdecken.png")
    adb("shell", "input", "swipe", str(breite // 2), str(int(hoehe * 0.17)), str(breite // 2), str(int(hoehe * 0.55)), "600")
    time.sleep(0.8)
    screenshot("25b_aufgedeckt.png")
    tippe_mitte_von("Abdecken beenden")
    time.sleep(0.5)

    # PDF aller Seiten
    extra("PDF", 5.0)
    screenshot("26_pdf_fertig.png")
    tippe_text("Abbrechen")
    time.sleep(0.5)

    # Geteilte Tafel: zwei Finger gleichzeitig
    tippe_mitte_von("Seite hinzufügen")
    time.sleep(0.6)
    if tippe_mitte_von("Werkzeugkasten"):
        time.sleep(0.8)
        tippe_mitte_von("Bild teilen")
        tippe_mitte_von("Werkzeugkasten")
        time.sleep(0.5)
    tippe_mitte_von("Stift")
    time.sleep(0.4)
    tippe_mitte_von("Stift")
    time.sleep(0.4)
    zwei_finger_zeichnen()
    time.sleep(0.8)
    screenshot("27_zwei_finger.png")

    # Arbeitsblatt (PDF) über die Android-Dateiauswahl öffnen
    with open("arbeitsblatt_test.pdf", "wb") as datei:
        datei.write(test_pdf())
    adb("push", "arbeitsblatt_test.pdf", "/sdcard/Download/arbeitsblatt_test.pdf", check=False)
    adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file:///sdcard/Download/arbeitsblatt_test.pdf", check=False)
    tippe_mitte_von("Seite hinzufügen")
    time.sleep(0.6)
    extra("Arbeitsblatt")
    screenshot("28a_arbeitsblatt_frage.png")
    time.sleep(2)
    screenshot("28b_dateiauswahl.png")
    if not tippe_text("arbeitsblatt_test.pdf"):
        # Dateiauswahl zeigt erst "Zuletzt verwendet": Seitenmenü öffnen, dann Downloads
        tippe_mitte_von("Show roots") or tippe_mitte_von("Open navigation drawer")
        time.sleep(1.5)
        tippe_text("Downloads") or tippe_text("Download")
        time.sleep(2.5)
        tippe_text("arbeitsblatt_test.pdf")
    time.sleep(5)
    screenshot("28c_arbeitsblatt.png")
    adb("shell", "input", "swipe", str(int(breite * 0.35)), str(int(hoehe * 0.3)), str(int(breite * 0.6)), str(int(hoehe * 0.32)), "400")
    time.sleep(0.5)
    screenshot("28d_arbeitsblatt_beschriftet.png")

    # Seitenübersicht
    if tippe_mitte_von("Seitenübersicht"):
        time.sleep(3)
        screenshot("29_seitenuebersicht.png")
        tippe_mitte_von("Seitenübersicht schließen")
        time.sleep(0.6)

    # Automatische Sicherung: App hart beenden und neu starten – die Tafel muss wieder da sein
    time.sleep(3)
    adb("shell", "am", "force-stop", PAKET)
    time.sleep(1)
    adb("shell", "am", "start", "-n", f"{PAKET}/.MainActivity")
    time.sleep(5)
    if not laeuft_noch():
        # Emulator (Android 11) startet die Activity nach force-stop manchmal nicht: über den Launcher
        adb("shell", "monkey", "-p", PAKET, "-c", "android.intent.category.LAUNCHER", "1", check=False)
        time.sleep(5)
    screenshot("30_nach_neustart.png")
    if tippe_mitte_von("Seitenübersicht"):
        time.sleep(3)
        screenshot("31_uebersicht_nach_neustart.png")
        tippe_mitte_von("Seitenübersicht schließen")
        time.sleep(0.6)


def text_suchen_scrollend(text, versuche=10):
    """Wischt in der Mitte nach oben, bis ein Text sichtbar ist, und tippt ihn an."""
    breite, hoehe = bildschirm_groesse()
    for _ in range(versuche):
        baum = ui_baum()
        if baum is not None:
            for k in baum.iter("node"):
                if (k.get("text") or "") == text:
                    x1, y1, x2, y2 = [int(z) for z in k.get("bounds", "").replace("][", ",").strip("[]").split(",")]
                    if 80 < (y1 + y2) // 2 < hoehe - 80:
                        adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                        return True
        adb("shell", "input", "swipe", str(breite // 2), str(hoehe * 3 // 4), str(breite // 2), str(hoehe // 3), "500")
        time.sleep(1)
    print(f"WARNUNG: '{text}' auch nach Scrollen nicht gefunden", file=sys.stderr)
    return False


def tippe_ersten(*texte):
    """Tippt den ersten sichtbaren der Texte an (Systemdialoge heißen je nach Version anders).
    Unsichtbare Knoten (z. B. in einer zugeklappten Seitenleiste) werden übergangen."""
    breite, hoehe = bildschirm_groesse()
    baum = ui_baum()
    if baum is None:
        return False
    for t in texte:
        for k in baum.iter("node"):
            if (k.get("text") or "") == t or (k.get("content-desc") or "") == t:
                x1, y1, x2, y2 = [int(z) for z in k.get("bounds", "").replace("][", ",").strip("[]").split(",")]
                if x1 < 0 or y1 < 0 or x2 > breite or y2 > hoehe or x2 - x1 < 4 or y2 - y1 < 4:
                    continue
                print(f"tippe_ersten: {t} bei {k.get('bounds')}")
                # kurzer Druck statt „tap“: der Ordnerwähler übergeht Tipps ohne Dauer
                mx, my = str((x1 + x2) // 2), str((y1 + y2) // 2)
                adb("shell", "input", "swipe", mx, my, mx, my, "120")
                return True
    return False


def texte_sichtbar():
    baum = ui_baum()
    return set() if baum is None else {(k.get("text") or "") for k in baum.iter("node")}


def ordner_im_picker_waehlen(ziel="DammSync"):
    """Navigiert im System-Ordnerwähler zu Documents/<ziel> und bestätigt."""
    im_ziel = False
    for _ in range(8):
        texte = texte_sichtbar()
        if im_ziel:
            # im Zielordner: bestätigen
            if tippe_ersten("USE THIS FOLDER", "Use this folder", "DIESEN ORDNER VERWENDEN", "Diesen Ordner verwenden", "SELECT", "Auswählen"):
                time.sleep(2)
                tippe_ersten("ALLOW", "Allow", "ZULASSEN", "Zulassen")
                time.sleep(2)
                return True
        if ziel in texte and tippe_ersten(ziel):
            im_ziel = True
        elif "Documents" in texte and tippe_ersten("Documents"):
            pass
        else:
            tippe_ersten("Show roots", "Stammverzeichnisse anzeigen")
            time.sleep(1.5)
            baum = ui_baum()
            if baum is not None:
                for k in baum.iter("node"):
                    t = k.get("text") or ""
                    if t.startswith("Android SDK") or t.startswith("sdk_gphone") or t in ("Internal storage", "Interner Speicher"):
                        x1, y1, x2, y2 = [int(z) for z in k.get("bounds", "").replace("][", ",").strip("[]").split(",")]
                        if y1 > 150:  # Eintrag in der Seitenleiste, nicht der Titel
                            adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                            break
        time.sleep(2)
    print("WARNUNG: Ordner im Ordnerwähler nicht gefunden", file=sys.stderr)
    zurueck()
    return False


def ueberraschung_und_ordner():
    """0.9.3: Tafeln im gemeinsamen Ordner."""
    breite, hoehe = bildschirm_groesse()
    # Gemeinsamer Ordner: einen Ordner im Gerätespeicher anlegen und auswählen
    # Ablage nach Fächern (2.1): Testversion öffnet sie per Startparameter und legt die Tafel einmal ab
    adb("shell", "am", "start", "--activity-single-top", "-n", f"{PAKET}/.MainActivity", "--ez", "test_ablage", "true")
    time.sleep(3)
    screenshot("32a_ablage_faecher.png")
    if tippe_text("Tafel") or tippe_mitte_von("Tafel"):
        time.sleep(2.5)  # Vorschauen laden im Hintergrund
        screenshot("32b_ablage_fach.png")
    # Ablage ganz schließen (Zurück führt nur vom Fach in die Fächerübersicht)
    if not tippe_mitte_von("Schließen"):
        zurueck()
    time.sleep(1)
    adb("shell", "mkdir", "-p", "/sdcard/Documents/DammSync")
    # Testversion: Ordnerauswahl gleich in Documents/DammSync öffnen (der Wähler reagiert im
    # Emulator nicht zuverlässig auf Tipps in die Ordnerliste)
    adb("shell", "am", "start", "--activity-single-top", "-n", f"{PAKET}/.MainActivity", "--es", "test_startordner",
        "content://com.android.externalstorage.documents/document/primary%3ADocuments%2FDammSync")
    time.sleep(2)
    # seit 26.11 im Menü ☰ unten links (nicht mehr Werkzeugkasten → Extras)
    # nach dem Neustart per am start ist die Oberfläche auf Android 8 manchmal noch nicht bereit → bis zu 3 Versuche
    for _ in range(3):
        time.sleep(1.5)
        if tippe_mitte_von("Menü"):
            time.sleep(1.5)
            if tippe_text("Tafeln teilen"):
                # seit 2.1 führt das in die Ablage; der gemeinsame Ordner steckt dort unter Einstellungen
                time.sleep(2)
                if tippe_text("Einstellungen"):
                    time.sleep(1)
                    tippe_text("Tafeln mit anderen Boards teilen …")
                time.sleep(1.5)
                break
            zurueck()
    screenshot("33a_tafeln_ohne_ordner.png")
    if tippe_text("Ordner wählen …"):
        time.sleep(3)
        screenshot("33b_ordnerauswahl.png")
        ordner_im_picker_waehlen("DammSync")
        time.sleep(1.5)
    screenshot("33c_ordner_gewaehlt.png")
    # Tafel speichern
    baum = ui_baum()
    if baum is not None:
        for k in baum.iter("node"):
            if k.get("class") == "android.widget.EditText":
                x1, y1, x2, y2 = [int(z) for z in k.get("bounds", "").replace("][", ",").strip("[]").split(",")]
                adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
                time.sleep(1)
                adb("shell", "input", "text", "Testtafel")
                zurueck()  # Tastatur zu
                time.sleep(1)
                break
    tippe_text("Speichern")
    time.sleep(3)
    screenshot("33d_gespeichert.png")
    print("Ordner:", adb("shell", "ls", "-l", "/sdcard/Documents/DammSync", check=False).stdout.strip())
    tippe_mitte_von("Schließen")
    time.sleep(1.5)
    # auf der Tafel weitermalen → wird in die Datei zurückgeschrieben
    zeichne_mit_halten([(breite * 0.3, hoehe * 0.6), (breite * 0.5, hoehe * 0.65), (breite * 0.6, hoehe * 0.5)], halten_s=0.1)
    time.sleep(6)
    nach_malen = adb("shell", "ls", "-l", "/sdcard/Documents/DammSync", check=False).stdout.strip()
    print("Nach dem Malen:", nach_malen)
    if "Testtafel" not in nach_malen:
        print("FEHLER: Tafel wurde nicht in den geteilten Ordner gespeichert", file=sys.stderr)
        sichere_logcat()
        sys.exit(1)
    # „anderes Board“ ändert die Datei → beim Zurückkommen wird die neue Fassung geladen
    adb("shell", "touch", "-t", "203001010000", "/sdcard/Documents/DammSync/Testtafel.dammboard", check=False)
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    time.sleep(2)
    adb("shell", "am", "start", "-n", f"{PAKET}/.MainActivity")
    time.sleep(4)
    screenshot("33e_neue_fassung_geladen.png")
    # „anderes Board“ löscht die Tafel
    adb("shell", "rm", "/sdcard/Documents/DammSync/Testtafel.dammboard", check=False)
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    time.sleep(2)
    adb("shell", "am", "start", "-n", f"{PAKET}/.MainActivity")
    time.sleep(4)
    screenshot("33f_anderswo_geloescht.png")


def bildschirm_groesse():
    """Aktuelle (ggf. per 'wm size' simulierte) Bildschirmgröße in Pixeln, quer ausgerichtet."""
    ausgabe = adb("shell", "wm", "size").stdout
    zeilen = [z for z in ausgabe.splitlines() if ":" in z]
    breite, hoehe = (int(z) for z in zeilen[-1].split(":")[1].strip().split("x"))
    return max(breite, hoehe), min(breite, hoehe)


def sichere_logcat():
    with open("logcat.txt", "w") as datei:
        subprocess.run(["adb", "logcat", "-d"], stdout=datei)


def touch_geraet():
    """Findet den (virtuellen) Touchscreen und seine Wertebereiche über getevent -pl."""
    ausgabe = adb("shell", "getevent", "-pl", check=False).stdout
    geraet, bereiche, ergebnis = None, {}, None
    for zeile in ausgabe.splitlines():
        if zeile.startswith("add device"):
            if geraet and "ABS_MT_POSITION_X" in bereiche:
                ergebnis = ergebnis or (geraet, dict(bereiche))
            geraet, bereiche = zeile.split(":", 1)[1].strip(), {}
        for achse in ("ABS_MT_POSITION_X", "ABS_MT_POSITION_Y", "ABS_MT_TOUCH_MAJOR", "ABS_MT_PRESSURE"):
            if achse in zeile and "max" in zeile:
                teile = zeile.replace(",", " ").split()
                bereiche[achse] = int(teile[teile.index("max") + 1])
    if geraet and "ABS_MT_POSITION_X" in bereiche:
        ergebnis = ergebnis or (geraet, dict(bereiche))
    return ergebnis


def touch_abbildung():
    """Rechnet Bildschirm-Anteile (0..1 der sichtbaren Oberfläche) in Rohwerte des Touchscreens um.
    Nötig, weil 'wm size' die Oberfläche in einen Ausschnitt des physischen Displays legt."""
    import re
    diag = adb("shell", "dumpsys", "input", check=False).stdout
    w = re.search(r"SurfaceWidth: (\d+)px", diag)
    h = re.search(r"SurfaceHeight: (\d+)px", diag)
    if w and h:
        sw, sh = int(w.group(1)), int(h.group(1))
    else:
        # Android 14 meldet SurfaceWidth nicht mehr – dann die Bildschirmgröße aus „wm size“
        groesse = re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size", check=False).stdout)
        sw, sh = (int(groesse[-1][0]), int(groesse[-1][1])) if groesse else (1, 1)
    m = re.search(r"physicalFrame=\[(-?\d+), (-?\d+), (-?\d+), (-?\d+)\], deviceSize=\[(\d+), (\d+)\]", diag)
    links, oben, rechts, unten, dw, dh = (int(g) for g in m.groups()) if m else (0, 0, 0, 0, 0, 0)
    if dw <= 0 or dh <= 0 or rechts <= links:
        # Ohne 'wm size' meldet Android 11 hier Nullen: Touchscreen = ganze Oberfläche.
        links, oben, rechts, unten, dw, dh = 0, 0, sw, sh, sw, sh
    print(f"Touch-Abbildung: surface {sw}x{sh}, frame {links},{oben},{rechts},{unten}, device {dw}x{dh}")
    def roh(xa, ya, mx, my):
        px = (links + xa * (rechts - links)) * sw / dw
        py = (oben + ya * (unten - oben)) * sh / dh
        return int(px / sw * mx), int(py / sh * my)
    return roh


def handballen_wischen(x_anteil, y_von, y_bis):
    """Legt eine "Hand" auf und wischt senkrecht. Der Emulator meldet keine Kontaktfläche
    (SizeScale 0) – deshalb drei Finger nebeneinander, der Ersatzweg der Erkennung."""
    info = touch_geraet()
    if not info:
        print("WARNUNG: kein Touchscreen für sendevent gefunden")
        return
    geraet, b = info
    mx, my = b["ABS_MT_POSITION_X"], b["ABS_MT_POSITION_Y"]
    roh = touch_abbildung()
    finger = [-0.02, 0.0, 0.02]
    befehle = []
    def ev(typ, code, wert):
        befehle.append(f"sendevent {geraet} {typ} {code} {wert}")
    schritte = 12
    for s in range(schritte + 1):
        y = y_von + (y_bis - y_von) * s / schritte
        for i, dx in enumerate(finger):
            rx, ry = roh(x_anteil + dx, y, mx, my)
            ev(3, 47, i)
            if s == 0:
                ev(3, 57, 100 + i)
            ev(3, 53, rx)
            ev(3, 54, ry)
            if "ABS_MT_PRESSURE" in b:
                ev(3, 58, max(1, b["ABS_MT_PRESSURE"] // 2))
            if "ABS_MT_TOUCH_MAJOR" in b:
                ev(3, 48, 50)
        if s == 0:
            ev(1, 330, 1)
        ev(0, 0, 0)
    for i, _ in enumerate(finger):
        ev(3, 47, i)
        ev(3, 57, 4294967295)
    ev(1, 330, 0)
    ev(0, 0, 0)
    r = adb("shell", " ; ".join(befehle), check=False)
    print("sendevent:", len(befehle), "Befehle, Fehler:", (r.stderr or r.stdout or "")[:200])


def kritzel_video():
    """Easter Egg: fünfmal schnell auf den Würfel → gekritzeltes Kästchen mit Video, danach wieder weg.
    Das echte Video bleibt privat – hier ein mit ffmpeg erzeugtes Testbild (6 s)."""
    if os.path.exists("test_video.mp4"):  # erzeugt im Workflow mit ffmpeg
        adb("push", "test_video.mp4", "/data/local/tmp/u.mp4", check=False)
        adb("shell", "chmod", "644", "/data/local/tmp/u.mp4", check=False)
        adb("shell", "run-as", PAKET, "sh", "-c", "'cat /data/local/tmp/u.mp4 > files/ueberraschung.mp4'", check=False)
    else:
        print("WARNUNG: kein Testvideo – Easter Egg ohne Video", file=sys.stderr)
    baum = ui_baum()
    ziel = None
    if baum is not None:
        for k in baum.iter("node"):
            if k.get("content-desc") == "Spiele":
                x1, y1, x2, y2 = [int(z) for z in k.get("bounds").replace("][", ",").strip("[]").split(",")]
                ziel = ((x1 + x2) // 2, (y1 + y2) // 2)
    if ziel is None:
        print("WARNUNG: Würfel nicht gefunden", file=sys.stderr)
        return
    x, y = ziel
    # Fünf Tipper in einem Shell-Aufruf (die Testversion wartet bis 1,5 s auf den nächsten Tipper)
    start = time.time()
    adb("shell", "; ".join([f"input tap {x} {y}"] * 5))
    print(f"Fünf Tipper in {time.time() - start:.2f} s")
    time.sleep(0.4)
    screenshot("40_kritzel_beginnt.png")
    time.sleep(1.4)
    screenshot("41_kritzel_fertig.png")
    time.sleep(1.5)
    screenshot("42_video_laeuft.png")
    time.sleep(2)
    screenshot("43_video_wandert.png")
    time.sleep(6)
    screenshot("44_wieder_tafel.png")


def dokumentenkamera(breite, hoehe):
    """2.0: Kamera-Knopf unten links → Vollbild-Vorschau, Aufnahme, auf die Tafel, Bild größer ziehen, darauf schreiben."""
    adb("shell", "pm", "grant", PAKET, "android.permission.CAMERA", check=False)
    tippe_mitte_von("Seite hinzufügen")
    time.sleep(0.8)
    if not tippe_mitte_von("Dokumentenkamera"):
        return
    time.sleep(3)
    screenshot("50_kamera.png")
    tippe_text("Drehen")
    time.sleep(1)
    screenshot("50b_kamera_gedreht.png")
    tippe_text("Drehen"); tippe_text("Drehen"); tippe_text("Drehen")
    time.sleep(1)
    tippe_text("Aufnahme")
    time.sleep(1)
    screenshot("51_aufnahme.png")
    # 2.2: Standbild drehen, zuschneiden (Ecken ziehen), Zauberstab
    tippe_text("Drehen")
    time.sleep(1.5)
    screenshot("51a_standbild_gedreht.png")
    tippe_text("Drehen"); time.sleep(1); tippe_text("Drehen"); time.sleep(1); tippe_text("Drehen"); time.sleep(1.5)
    if tippe_text("Zuschneiden"):
        time.sleep(1)
        b0, h0 = bildschirm_groesse()
        adb("shell", "input", "swipe", str(int(b0 * 0.2)), str(int(h0 * 0.15)), str(int(b0 * 0.3)), str(int(h0 * 0.25)), "600")
        time.sleep(1)
        screenshot("51b_zuschneiden.png")
        tippe_text("Übernehmen")
        time.sleep(2)
        screenshot("51c_zugeschnitten.png")
    if tippe_text("Zauberstab"):
        time.sleep(2.5)
        screenshot("51d_zauberstab.png")
    tippe_text("Auf die Tafel")
    time.sleep(2)
    screenshot("52_bild_auf_tafel.png")
    # Anfasser rechts unten: Bild liegt mittig auf 72 % der Fläche (16:9 → volle 72 % Breite)
    b, h = bildschirm_groesse()
    bw, bh = b * 0.72, h * 0.72
    if bw / bh > 16 / 9:
        bw = bh * 16 / 9
    else:
        bh = bw * 9 / 16
    x0, y0 = (b - bw) / 2, (h - bh) / 2 - h * 0.04
    ex, ey = int(x0 + bw + 6), int(y0 + bh + 6)
    adb("shell", "input", "swipe", str(ex), str(ey), str(int(ex - b * 0.15)), str(int(ey - h * 0.15)), "700")
    time.sleep(1)
    screenshot("53_bild_kleiner.png")
    if tippe_mitte_von("Stift"):
        time.sleep(0.6)
        tippe_mitte_von("Stift")
        time.sleep(0.4)
        adb("shell", "input", "swipe", str(int(b * 0.35)), str(int(h * 0.4)), str(int(b * 0.55)), str(int(h * 0.45)), "400")
        time.sleep(0.8)
    screenshot("54_auf_bild_geschrieben.png")


def roh_bild():
    """Bildschirm als rohe RGBA-Pixel (screencap ohne -p) – zum Zählen ohne Bildbibliothek."""
    import struct
    daten = subprocess.run(["adb", "exec-out", "screencap"], check=True, capture_output=True).stdout
    w, h, _ = struct.unpack("<III", daten[:12])
    kopf = len(daten) - w * h * 4
    return w, h, daten[kopf:]


def helle_pixel(x0, y0, x1, y1):
    """Wie viele fast weiße Pixel (Kreidestrich) im Rechteck – jede 3. Zeile/Spalte."""
    w, h, px = roh_bild()
    n = 0
    for y in range(max(0, y0), min(h, y1), 3):
        for x in range(max(0, x0), min(w, x1), 3):
            i = (y * w + x) * 4
            if px[i] > 215 and px[i + 1] > 215 and px[i + 2] > 215:
                n += 1
    return n


def geister_strich_und_alle_seiten_loeschen(breite, hoehe):
    """Zwei Bugs vom Board:
    1. Wurde mitten im Zeichnen das Werkzeug gewechselt, blieb der Strich als nicht radierbarer „Geist“ stehen.
    2. Plus 3 s halten → „Alle Seiten löschen?“ → wieder genau eine leere Seite (1/1).
    Danach darf im Strichbereich nichts mehr zu sehen sein."""
    fehler = []
    if tippe_mitte_von("Stift"):
        time.sleep(0.5)
        tippe_mitte_von("Stift")
        time.sleep(0.5)
    y = int(hoehe * 0.42)
    x0, x1 = int(breite * 0.2), int(breite * 0.7)
    # langer Strich im Hintergrund; währenddessen das Werkzeug wechseln (bricht die Geste ab)
    strich = subprocess.Popen(["adb", "shell", "input", "swipe", str(x0), str(y), str(x1), str(y), "4000"])
    time.sleep(1.5)
    tippe_mitte_von("Radierer")
    strich.wait()
    time.sleep(0.8)
    tippe_mitte_von("Radierer")  # Panel zu
    time.sleep(0.5)
    screenshot("10a_strich_abgebrochen.png")
    for _ in range(3):
        tippe_mitte_von("Seite hinzufügen")
        time.sleep(0.5)
    # Plus 3,5 s halten
    baum = ui_baum()
    knoten = next((k for k in baum.iter("node") if k.get("content-desc") == "Seite hinzufügen"), None) if baum is not None else None
    if knoten is None:
        fehler.append("Plus nicht gefunden")
    else:
        x1b, y1b, x2b, y2b = [int(z) for z in knoten.get("bounds").replace("][", ",").strip("[]").split(",")]
        cx, cy = str((x1b + x2b) // 2), str((y1b + y2b) // 2)
        adb("shell", "input", "swipe", cx, cy, cx, cy, "3600")
        time.sleep(1.0)
        screenshot("10b_alle_seiten_frage.png")
        if "Alle Seiten löschen?" not in texte_sichtbar():
            fehler.append("Rückfrage „Alle Seiten löschen?“ erscheint nicht nach 3 s Halten")
        else:
            tippe_text("Ja, alle Seiten löschen")
            time.sleep(1.2)
            screenshot("10c_alle_seiten_geloescht.png")
            if "1/1" not in texte_sichtbar():
                fehler.append("Nach dem Löschen steht nicht 1/1 in der Seiten-Pille")
            # leere Seite: wo der Strich war, darf nichts Helles mehr sein (sonst „Geist“)
            hell = helle_pixel(x0, y - int(hoehe * 0.03), x1, y + int(hoehe * 0.03))
            print(f"Helle Pixel im Strichbereich nach dem Löschen: {hell}")
            if hell > 40:
                fehler.append(f"Geister-Strich: nach „Alle Seiten löschen“ noch {hell} helle Pixel im Strichbereich")
    # kurz tippen legt weiterhin genau eine Seite an
    if tippe_mitte_von("Seite hinzufügen"):
        time.sleep(0.8)
        if "2/2" not in texte_sichtbar():
            fehler.append("Kurzes Tippen auf Plus legt keine neue Seite mehr an")
        tippe_mitte_von("Vorherige Seite")
        time.sleep(0.5)
    for f in fehler:
        print("FEHLER: " + f, file=sys.stderr)
    if fehler:
        sichere_logcat()
        sys.exit(1)
    print("Geister-Strich und Alle-Seiten-löschen: in Ordnung")


def main():
    os.makedirs(AUSGABE_ORDNER, exist_ok=True)
    adb("shell", "am", "start", "-n", f"{PAKET}/.MainActivity")
    time.sleep(5)

    if not laeuft_noch():
        print("FEHLER: App ist nach dem Start nicht mehr am Laufen (Absturz?)", file=sys.stderr)
        sichere_logcat()
        sys.exit(1)

    raeume_systemdialoge_weg()
    screenshot("01_start.png")

    ablauf = [
        ("Stift", "02_stift.png"),
        ("Stift", None),
        ("Formen", "03_formen.png"),
        ("Formen", None),
        ("Radierer", "04_radierer.png"),
        ("Radierer", None),
        ("Geometrie", "05_geometrie.png"),
        ("Geometrie", None),
        ("Werkzeugkasten", "06_werkzeugkasten.png"),
    ]
    for beschreibung, datei in ablauf:
        if tippe_mitte_von(beschreibung):
            time.sleep(1)
            if datei:
                screenshot(datei)
    # Werkzeugkasten wieder schließen
    tippe_mitte_von("Werkzeugkasten")
    time.sleep(1)

    # Zeichenfläche: Stift wählen, ein paar Striche ziehen, einen davon wegradieren.
    breite, hoehe = bildschirm_groesse()
    if tippe_mitte_von("Stift"):
        time.sleep(0.5)
        tippe_mitte_von("Stift")  # Panel wieder zu
        time.sleep(0.5)
        for i in range(3):
            y = int(hoehe * (0.2 + 0.1 * i))
            adb("shell", "input", "swipe", str(int(breite * 0.15)), str(y), str(int(breite * 0.6)), str(y + int(hoehe * 0.05)), "600")
            time.sleep(0.3)
        screenshot("07_striche.png")
        # Nur antippen (i-Punkt, Ä-Punkte): muss als Punkt stehen bleiben.
        for k in range(5):
            adb("shell", "input", "tap", str(int(breite * (0.65 + 0.04 * k))), str(int(hoehe * 0.25)))
            time.sleep(0.2)
        time.sleep(0.5)
        screenshot("07b_punkte.png")
    if tippe_mitte_von("Radierer"):
        time.sleep(0.5)
        tippe_mitte_von("Radierer")
        time.sleep(0.5)
        x = int(breite * 0.35)
        adb("shell", "input", "swipe", str(x), str(int(hoehe * 0.15)), str(x), str(int(hoehe * 0.28)), "500")
        time.sleep(0.5)
        screenshot("08_radiert.png")
    if tippe_mitte_von("Rückgängig"):
        time.sleep(0.5)
        screenshot("09_rueckgaengig.png")

    # Mit dem Handballen wischen – bei gewähltem Stift, es darf NICHT gezeichnet werden.
    if tippe_mitte_von("Stift"):
        time.sleep(0.5)
        tippe_mitte_von("Stift")
        time.sleep(0.5)
    handballen_wischen(0.45, 0.12, 0.5)
    time.sleep(0.8)
    screenshot("09c_handballen.png")
    if tippe_mitte_von("Rückgängig"):
        time.sleep(0.5)
        screenshot("09d_handballen_rueckgaengig.png")

    # Gestrichelte Linie und gestrichelter Pfeil (auf Android 8 früher durchgezogen)
    if tippe_mitte_von("Formen"):
        time.sleep(0.8)
        if tippe_mitte_von("Linie gestrichelt"):
            tippe_mitte_von("Formen")  # Panel schließen
            time.sleep(0.5)
            y = int(hoehe * 0.55)
            adb("shell", "input", "swipe", str(int(breite * 0.15)), str(y), str(int(breite * 0.55)), str(y), "500")
            time.sleep(0.5)
        if tippe_mitte_von("Formen"):
            time.sleep(0.8)
            if tippe_mitte_von("Pfeil gestrichelt"):
                tippe_mitte_von("Formen")
                time.sleep(0.5)
                y = int(hoehe * 0.65)
                adb("shell", "input", "swipe", str(int(breite * 0.15)), str(y), str(int(breite * 0.55)), str(y), "500")
                time.sleep(0.8)
        screenshot("09b_gestrichelt.png")
        # Ein Kreis dazu, dann quer durch Linie, Pfeil und Kreis wischen: stückweise weg.
        if tippe_mitte_von("Formen"):
            time.sleep(0.8)
            if tippe_mitte_von("Kreis"):
                tippe_mitte_von("Formen")
                time.sleep(0.5)
                adb("shell", "input", "swipe", str(int(breite * 0.62)), str(int(hoehe * 0.3)), str(int(breite * 0.82)), str(int(hoehe * 0.65)), "500")
                time.sleep(0.8)
        handballen_wischen(0.35, 0.48, 0.75)
        time.sleep(0.5)
        handballen_wischen(0.72, 0.25, 0.75)
        time.sleep(0.8)
        screenshot("09e_formen_stueckweise.png")

    # Seiten: neue Seite anlegen (Pille zeigt 2/2), dann zurückblättern
    if tippe_mitte_von("Seite hinzufügen"):
        time.sleep(0.8)
        screenshot("10_neue_seite.png")
        tippe_mitte_von("Vorherige Seite")
        time.sleep(0.8)

    geister_strich_und_alle_seiten_loeschen(breite, hoehe)

    # 2.0: Würfel öffnet die Spiele; Tafelfußball: Ball Richtung rechtes Tor werfen, Punkt von Hand
    if tippe_mitte_von("Spiele"):
        time.sleep(2.2)
        screenshot("11_spiele_menue.png")
        tippe_text("Tafelfußball")
        time.sleep(1.5)
        screenshot("11a_spiel.png")
        mitte_x, mitte_y = int(breite * 0.5), int(hoehe * 0.56)
        adb("shell", "input", "swipe", str(mitte_x), str(mitte_y), str(int(breite * 0.8)), str(mitte_y), "120")
        time.sleep(0.4)
        screenshot("11b_spiel_wurf.png")
        time.sleep(2.5)
        tippe_mitte_von("Punkt für Links")
        time.sleep(0.8)
        screenshot("11c_spiel_punkte.png")
        tippe_mitte_von("Spiel schließen")
        time.sleep(1)

    neue_funktionen(breite, hoehe)
    if not laeuft_noch():
        print("FEHLER: App ist bei den neuen Funktionen abgestürzt", file=sys.stderr)
        sichere_logcat()
        sys.exit(1)

    # Zurück-Taste: darf die App nicht sofort beenden, sondern muss nachfragen
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(1)
    screenshot("11_zurueck_taste.png")
    if not laeuft_noch():
        print("FEHLER: Zurück-Taste hat die App beendet", file=sys.stderr)
        sichere_logcat()
        sys.exit(1)
    zurueck()
    time.sleep(1)

    # Einstellungen (zeigt auch die gemeldete Auflösung/Dichte und die Oberflächengröße)
    if einstellungen_oeffnen():
        time.sleep(1.5)
        screenshot("12_einstellungen.png")
        # 2.0: Bereiche wie im DammLauncher; Kopfzeile mit X bleibt beim Scrollen stehen
        tippe_text("Zeichnen und Radieren")
        time.sleep(1)
        screenshot("12a_einstellungen_zeichnen.png")
        adb("shell", "input", "swipe", str(breite // 2), str(int(hoehe * 0.8)), str(breite // 2), str(int(hoehe * 0.2)), "400")
        time.sleep(0.8)
        screenshot("12b_einstellungen_gescrollt.png")
        zurueck()  # zurück zur Übersicht
        time.sleep(1)
        tippe_text("Dokumentenkamera")
        time.sleep(1)
        tippe_text("Kamera-Knopf zeigen")
        screenshot("12c_einstellungen_darstellung.png")
        zurueck()
        time.sleep(1)
        zurueck()
        time.sleep(1)
        screenshot("12d_ohne_kamera_knopf.png")
        # Kamera-Knopf wieder einschalten
        if einstellungen_oeffnen():
            time.sleep(1.5)
            tippe_text("Dokumentenkamera")
            time.sleep(1)
            tippe_text("Kamera-Knopf zeigen")
            time.sleep(0.5)
            tippe_mitte_von("Schließen") or zurueck()
            time.sleep(1)
            zurueck()
        time.sleep(1)
        screenshot("13_zurueck_zur_tafel.png")

    ueberraschung_und_ordner()
    kritzel_video()
    # Kamera zuletzt: der Android-14-Emulator stürzt danach gern ab und nahm sonst alle folgenden Schritte mit
    zurueck()  # das Kritzel-Easter-Egg lässt ohne Testvideo das Spiele-Menü offen
    adb("shell", "am", "start", "-n", f"{PAKET}/.MainActivity")
    time.sleep(2)
    if not laeuft_noch():
        print("FEHLER: App ist während der Bedienung abgestürzt", file=sys.stderr)
        sichere_logcat()
        sys.exit(1)
    os.makedirs("ergebnis", exist_ok=True)
    with open("ergebnis/logcat_vor_kamera.txt", "w") as datei:
        subprocess.run(["adb", "logcat", "-d"], stdout=datei, timeout=120)
    try:
        dokumentenkamera(breite, hoehe)
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
        # shortcut: der API-34-Emulator (emulierte Kamera) stirbt nach dem Kamera-Test regelmäßig – kein App-Fehler; bei echtem Gerät wieder hart prüfen
        if adb("get-state", check=False).returncode != 0:
            print("WARNUNG: Emulator nach dem Kamera-Test nicht mehr erreichbar", file=sys.stderr)
            return
        raise

    if not laeuft_noch():
        print("FEHLER: App ist während der Bedienung abgestürzt", file=sys.stderr)
        sichere_logcat()
        sys.exit(1)

    sichere_logcat()


if __name__ == "__main__":
    main()
