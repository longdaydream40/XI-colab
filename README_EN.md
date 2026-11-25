# XIcolab

<img src="assets/brand/xicolab.png" width="96" height="96" alt="XIcolab avatar">

[简体中文](README.md) · **English**

Run **ComfyUI** on Google Colab from an Android or Windows client. Choose a GPU, check your Colab balance, map selected Google Drive folders, and open the canvas once it is ready. Releasing a runtime does not delete files that have already been written back to Drive.

**[Download for Android](https://github.com/longdaydream40/XI-colab/releases/download/1.1.2-comfyui.1/XIcolab-Android.apk)** · **[Download for Windows x64](https://github.com/longdaydream40/XI-colab/releases/download/1.1.2-comfyui.1/XIcolab-Windows-x64.exe)** · [Preview release](https://github.com/longdaydream40/XI-colab/releases/tag/1.1.2-comfyui.1)

## How it works

| Component | Role |
| --- | --- |
| Android / Windows client | Pair with the controller, select a GPU, manage mappings and downloads, and open ComfyUI. |
| Your Linux controller | Store credentials and settings, allocate or release the runtime, and issue short-lived Drive access tokens. Both clients can use the same controller. |
| Google Colab runtime | Run ComfyUI, mount selected Drive folders, and download models directly from Hugging Face, Civitai, or a download URL. Canvas and model traffic do not go through the controller. |

You need a Linux controller that your clients can reach and a paid Colab account with available Compute Units. Google Drive and Colab can use different Google accounts.

## Get started

### 1. Install the client

- **Android 8.0 or later:** Install the signed APK linked above. Installing the app does not start a controller.
- **Windows 10 / 11 x64:** Run the single-file `.exe` above. It includes .NET; the embedded canvas still needs the Microsoft Edge WebView2 Runtime. See the [Windows build guide](clients/windows/README.md) to build from source.

### 2. Start the controller on Linux

Install `uv` and use Python 3.12–3.14. Enable the Google Drive API in your Google Cloud project, create a **Desktop app** OAuth client, and save the downloaded configuration as `~/.config/easycolab/drive-client.json`. Keep it out of Git. For personal Gmail accounts in a project in testing mode, make the audience external and add the accounts as test users.

```bash
git clone https://github.com/longdaydream40/XI-colab.git
cd XI-colab
uv sync --locked
uv run python -m comfy_backend pair
uv run python -m comfy_backend serve \
  --drive-oauth-config "$HOME/.config/easycolab/drive-client.json" \
  --google-callback http://127.0.0.1:8767/google/callback
```

Run `pair` only during initial setup; running it again replaces the existing pairing token. The default client address, `http://100.126.201.48:8765`, belongs to this project's current Tailscale controller. For another machine, configure its listening address and encrypted connection as described in the [deployment guide](docs/backend/README.md), then update the client address. Do not expose the control interface to the public internet.

Colab also needs an HTTPS route to the controller's Token Broker. Install `cloudflared` on the controller for a temporary tunnel, or configure a fixed endpoint as described in the [deployment guide](docs/backend/README.md). A client that can pair is not proof that Colab can reach the broker.

### 3. Pair, authorize, map folders, and start

1. Enter your controller's address and pairing token. Authorize **Google Drive** first, then **Colab**. For Desktop Drive OAuth, open the authorization link in a browser on the controller, or use a local port forward for the callback. Opening it directly on a phone returns to the phone's own `127.0.0.1`. In the second step, enter the one-time Colab code shown by Google. Other clients paired with the same controller do not need to repeat Google sign-in.
2. Map your Drive folders. The `logs` folder must already exist and be writable. Add `loras`, `diffusion_models`, `workflows`, `output`, or other folders as needed. Leave the relative path empty when selecting the final folder directly. To restore your own Krea 2 environment, see the [sample mappings](docs/backend/krea2-mappings.example.json).
3. **Save mappings → run preflight → choose a GPU → start.** T4, L4, G4, A100, and H100 are selectable, subject to Colab availability and the account's allowance. Preflight checks access and required files; the runtime checks the actual mounts after allocation.
4. Once the runtime is **running**, open ComfyUI. The default idle timeout is 30 minutes; polling does not reset it. After stopping, wait for confirmation that the runtime was released. If write-back is unconfirmed, do not assume that your outputs reached Drive.

## Shared settings and your files

- Saved **mappings and download credentials** are shared by clients using the same controller. Clients can see whether a key is configured, not its value. Unsaved drafts stay local. Saving replaces the complete mapping, and it cannot be edited while a runtime is active.
- Models and outputs use the selected Drive folders; the entire Drive is not copied to the controller. Colab writes model downloads directly into writable Drive destinations. A preview is not a saved output; the workflow must write to the mapped output folder.
- Google refresh tokens stay on the controller. Drive mounting receives a short-lived Drive token. Folder mappings are not a Google permission boundary; install only trusted ComfyUI nodes and keep pairing tokens and workbench passwords private. Status and feedback can be archived in Drive.

## Preview notes

- Both clients offer Dark and Light themes. The Android canvas can open the system file picker. If embedding fails, use the system browser from the workbench screen.
- The selected download format supplies the filename extension. Leave the name empty to use the source name, or leave optional fields empty to use their defaults. The controller must be updated to use all of the new defaults.
- The Android package signature and local Android/backend tests were verified, and the Windows frontend was cross-built. The current controller has been verified to read Drive folders and Colab balance. The preview has not been validated for image generation on a physical Android device.
- `app.py`, `EasyColab_Server.ipynb`, `windows_app/`, `macos_app/`, `ios_app/`, and the original Windows build workflow are retained from upstream. They are not part of the XI-colab startup path.

[Backend deployment and authorization](docs/backend/README.md) · [Control API reference](docs/backend/API.zh-CN.md) · [Apache 2.0 license](LICENSE)

Based on [EasyColab](https://github.com/wy51ai/easycolab). This project is not affiliated with Google or ComfyUI. Follow Google's [Colab runtime rules](https://research.google.com/colaboratory/faq.html).
