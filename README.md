# Desk Buddy

An Android app that turns an old phone (made for a Galaxy A42 5G) into a desk companion. Swipe left and right to move between four screens:

1. **Pet**: animated eyes that blink, look around, follow your finger, show hearts when you tap, get dizzy if you poke too much, look determined while you focus, and fall asleep at night.
2. **Dashboard**: a big clock, today's weather and your next calendar events.
3. **Pomodoro**: a focus/break timer with a progress ring and a chime. The pet reacts to it.
4. **PC control**: buttons that control your computer (media keys, shortcuts, apps, websites).
5. **Screen**: your PC's second monitor, live, with touch control.

Tap the ⚙ gear (top right) for settings.

---

## 1a. Easiest: let GitHub build it (no Android Studio)

1. Create a free account at github.com. Click **+ > New repository**, name it `DeskBuddy`, and click **Create repository**.
2. Click **uploading an existing file**. Open the unzipped `DeskBuddy` folder, select **everything inside it** (including the `.github` folder), drag it onto the page, and click **Commit changes**.
3. Open the **Actions** tab. A "Build Desk Buddy APK" run starts on its own and takes about 3 to 5 minutes. A green check means it worked.
4. On the A42, open the repo's **Releases** page (`https://github.com/<you>/<repo>/releases/latest`) and download **DeskBuddy.apk**.
5. Tap it and allow **Install unknown apps** for the app you opened it with.

If the run shows a red ✗, click it, open the failed step, and copy the error text.

## 1b. Or build it with Android Studio (about 20 minutes the first time)

**On the A42:**
1. Settings > About phone > Software information. Tap **Build number** 7 times to unlock Developer options.
2. Settings > Developer options. Turn on **USB debugging**.

**On your computer:**
1. Install **Android Studio** (free): https://developer.android.com/studio
2. Unzip `DeskBuddy.zip`. In Android Studio choose **Open** and pick the `DeskBuddy` folder.
3. Wait for it to finish syncing (the progress bar at the bottom). If it offers to upgrade the Android Gradle plugin or install a missing SDK, say yes.
4. Plug the A42 in with USB. On the phone, tap **Allow** on the "Allow USB debugging?" prompt.
5. Choose the phone in the device menu at the top and press the green ▶ **Run** button.

Desk Buddy opens on the phone and stays installed after you unplug it.

## 2. First-time setup in the app

- Allow calendar access when asked. It shows events from calendars synced to the phone, so sign in to your Google account on the phone if you want your Google Calendar.
- Tap ⚙ and enter your **city** for weather. Weather comes from Open-Meteo, which is free and needs no account.
- Choose your Pomodoro lengths.

## 3. PC control buttons (optional)

1. Install Python 3 from https://www.python.org (on Windows, tick "Add Python to PATH").
2. Double-click `start_helper.bat` in the `pc-helper` folder. The first time, it installs what it needs. (On a Mac, run `python -m pip install pynput` and then `python desk_buddy_helper.py` instead.)
3. It prints a **PC address** and a **pairing code**. Enter both in the app's ⚙ settings.
4. Swipe to the PC page. Your buttons appear there. The phone and PC must be on the same Wi-Fi.

- **Windows:** allow Python through the firewall on *Private* networks if asked.
- **Mac:** allow Terminal in System Settings > Privacy & Security > Accessibility so it can press keys.

### Changing the buttons
Edit `desk_buddy_buttons.json` (it's created next to the script the first time it runs), then tap **Reload** in the app. Each button uses one of these:

```json
{"label": "Play / Pause", "keys": "media_play_pause"}
{"label": "Mute mic",     "keys": "ctrl+shift+m"}
{"label": "Spotify",      "open": "spotify"}
{"label": "Gmail",        "url": "https://mail.google.com"}
{"label": "Sleep",        "run": "rundll32.exe powrprof.dll,SetSuspendState 0,1,0"}
```

Key names: `ctrl`, `shift`, `alt`, `win`/`cmd`, `enter`, `esc`, `tab`, `space`, `up`/`down`/`left`/`right`, `f1`–`f12`, single letters, and media keys (`media_play_pause`, `media_next`, `media_previous`, `media_volume_up`, `media_volume_down`, `media_volume_mute`).

To start the helper automatically on Windows, put a shortcut to `start_helper.bat` in the Startup folder (press Win+R and type `shell:startup`).

## 4. Second monitor (SCREEN tab)

Desk Buddy can be a real extra monitor for your PC: Windows extends the desktop onto it, and you can drag windows there.

**One-time setup on the PC:** install the free Virtual Display Driver, which adds a virtual monitor to Windows. Open PowerShell and run:

```
winget install --id=VirtualDrivers.Virtual-Display-Driver -e
```

(or download it from https://github.com/VirtualDrivers/Virtual-Display-Driver/releases). A new display appears in **Settings > System > Display**. Make sure it says **Extend these displays**, and drag it to the side of your main monitor where the phone sits. For a sharp picture, set its resolution to match the phone's shape, for example 1600 x 720.

**Using it:** open the **SCREEN** tab (or tap **Second monitor** on the PC tab). DeskBuddyHelper.exe finds the virtual monitor and streams it to the phone.
- Tap = click, drag = click and drag, long press = right-click, two-finger drag = scroll.
- The corner button switches to full screen (Back or the same button exits).
- With no virtual monitor installed, it shows your main screen instead (a mirror).
- It only streams while the SCREEN tab is open, to save battery and Wi-Fi.

Good for chat, music, stats and browsing. It isn't meant for games or smooth video.

## Tips for an always-on desk phone
- Turn on **Protect battery** (Settings > Battery > More battery settings). It caps charging at 85%, so an always-plugged-in battery doesn't swell.
- The app keeps the screen on while it's open and dims itself from 11 pm to 7 am. You can turn the dimming off in ⚙.
- The pet uses a black background, which saves power on the A42's AMOLED screen.
- To stop Desk Buddy, swipe up from the bottom edge to bring back the navigation bar.
