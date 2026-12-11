#!/usr/bin/env python3
"""Проверка исправления размеров корня в DiskUsage (раздув из-за bind-монтирований).

Запуск:  python tools/verify_fix.py
Нужно:   adb в PATH, телефон подключён по USB с отладкой по USB.

Что делает: считает на телефоне ОЖИДАЕМЫЙ суммарный объём корня "/" так же,
как это теперь делает исправленное приложение (каждая физическая ФС один раз,
без RAM/виртуальных), затем запускает приложение и просит назвать показанный
размер корня. Сравнивает факт с ожиданием.

Работает на любой сборке:
  - старая (с ошибкой)  -> покажет ~6247 ГБ   -> FAIL (ошибка ещё есть);
  - новая (исправленная) -> покажет ~469 ГБ    -> PASS.

Всё, кроме чтения числа с экрана, автоматизировано через adb.
"""

import subprocess
import sys
from pathlib import Path

PKG = "com.diskusage.ng"
LOG_PATH = Path(__file__).with_name("verify_fix.log")

# Ожидаемый размер корня должен отличаться от факта не больше чем на 3%.
TOLERANCE = 0.03


def adb(*args, timeout=25):
    """Вызов adb без пайлов на стороне устройства (пути не ломаются в Windows)."""
    try:
        p = subprocess.run(["adb", *args], capture_output=True, text=True,
                           timeout=timeout, encoding="utf-8", errors="replace")
        return p.returncode, (p.stdout or "") + (p.stderr or "")
    except subprocess.TimeoutExpired:
        return -1, "[timeout]"
    except FileNotFoundError:
        sys.exit("adb не найден в PATH. Установи platform-tools и добавь в PATH.")


def say(msg=""):
    print(msg, flush=True)
    with LOG_PATH.open("a", encoding="utf-8") as f:
        f.write(msg + "\n")


def expected_from_device():
    """Ожидаемый суммарный объём и свободно (ГиБ) по реальным разделам.

    Считаем df и берём каждое блочное устройство один раз: dm-* и sdc* (реальные
    разделы), пропуская tmpfs/overlay/fuse, /apex и файл-образ meta-overlayfs
    (он лежит внутри /data и уже посчитан).
    """
    rc, out = adb("shell", "df", "-k")
    if rc != 0 or "Filesystem" not in out:
        return None, None, "не удалось получить df с устройства"
    total_k = 0
    free_k = 0
    seen = set()
    for line in out.splitlines():
        parts = line.split()
        if len(parts) < 6:
            continue
        fs = parts[0]
        if not (fs.startswith("/dev/block/dm") or fs.startswith("/dev/block/sdc")):
            continue
        mount = parts[-1]
        if mount.startswith("/apex/") or "meta-overlayfs" in mount:
            continue
        if fs in seen:
            continue
        seen.add(fs)
        try:
            total_k += int(parts[1])
            free_k += int(parts[3])
        except ValueError:
            continue
    return total_k / 1024 / 1024, free_k / 1024 / 1024, None


def launch_app():
    adb("shell", "am", "force-stop", PKG)
    rc, out = adb("shell", "monkey", "-p", PKG, "-c",
                  "android.intent.category.LAUNCHER", "1")
    return rc == 0 or "Events injected" in out


def package_installed():
    _, out = adb("shell", "pm", "path", PKG)
    return PKG in out and "package:" in out


def close(a, b):
    if b <= 0:
        return False
    return abs(a - b) / b <= TOLERANCE


def main():
    if LOG_PATH.exists():
        LOG_PATH.unlink()
    say("=== Проверка размеров корня DiskUsage ===")

    rc, dev = adb("get-state")
    if "device" not in dev:
        say("Устройство не найдено по adb. Подключи телефон с отладкой по USB.")
        return 2

    if not package_installed():
        say(f"Приложение {PKG} не установлено. Сначала собери и установи APK.")
        return 2

    exp_total, exp_free, err = expected_from_device()
    if err:
        say("ОШИБКА: " + err)
        return 2
    say(f"Ожидаемый размер корня (по разделам телефона): {exp_total:.0f} ГБ")
    say(f"Ожидаемое свободно: {exp_free:.0f} ГБ")

    launch_app()
    say("")
    say("Запустил приложение. Открой корневой раздел '/' (верхний уровень).")
    say("В строке размера корня читается общий объём в ГБ.")
    say("(подсказка: это тот экран, где раньше было 6247 ГБ)")
    say("")
    try:
        raw = input("Сколько ГБ показано у корня? Введи число: ").strip()
        shown = float(raw.replace(",", "."))
    except (ValueError, EOFError):
        say("Не понял число. Проверка прервана.")
        return 2

    say("")
    say("=== Результат ===")
    say(f"Показано в приложении: {shown:.0f} ГБ")
    say(f"Ожидалось:            {exp_total:.0f} ГБ")
    if close(shown, exp_total):
        say("PASS: размер корня совпадает с реальными разделами. Ошибка исправлена.")
        return 0
    if shown > exp_total * 3:
        say("FAIL: размер всё ещё раздут (старая сборка или ошибка осталась).")
        return 1
    say("FAIL: размер не совпадает с ожидаемым.")
    return 1


if __name__ == "__main__":
    sys.exit(main())
