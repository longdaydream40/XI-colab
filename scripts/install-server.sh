#!/usr/bin/env bash
# XIcolab One-Line Linux Server Installer & Service Manager
# Usage:
#   curl -fsSL https://raw.githubusercontent.com/longdaydream40/XI-colab/main/scripts/install-server.sh | bash
#   bash scripts/install-server.sh
set -euo pipefail

REPO_URL="${XICOLAB_REPO_URL:-https://github.com/longdaydream40/XI-colab.git}"
REPO_BRANCH="${XICOLAB_REPO_BRANCH:-main}"
TARBALL_URL="https://github.com/longdaydream40/XI-colab/archive/refs/heads/${REPO_BRANCH}.tar.gz"
NONINTERACTIVE="${XICOLAB_NONINTERACTIVE:-0}"

# Colors when stdout is a terminal
if [[ -t 1 ]]; then
  C_RESET=$'\033[0m'; C_BOLD=$'\033[1m'; C_GOLD=$'\033[33m'
  C_GREEN=$'\033[32m'; C_CYAN=$'\033[36m'; C_RED=$'\033[31m'; C_DIM=$'\033[2m'
else
  C_RESET=""; C_BOLD=""; C_GOLD=""; C_GREEN=""; C_CYAN=""; C_RED=""; C_DIM=""
fi

info() { printf "%s[XIcolab]%s %s\n" "${C_CYAN}${C_BOLD}" "${C_RESET}" "$*"; }
ok()   { printf "%s[  OK  ]%s %s\n" "${C_GREEN}${C_BOLD}" "${C_RESET}" "$*"; }
warn() { printf "%s[ WARN ]%s %s\n" "${C_GOLD}${C_BOLD}" "${C_RESET}" "$*"; }
err()  { printf "%s[ERROR ]%s %s\n" "${C_RED}${C_BOLD}" "${C_RESET}" "$*" >&2; }

# Detect interactive TTY even when piped via `curl ... | bash`
TTY_IN=""
if [[ "${NONINTERACTIVE}" != "1" ]]; then
  if [[ -r /dev/tty ]]; then
    TTY_IN="/dev/tty"
  elif [[ -t 0 ]]; then
    TTY_IN="/dev/stdin"
  fi
fi

prompt_val() {
  local prompt="$1" default="$2" varname="$3" ans=""
  if [[ -n "${TTY_IN}" ]]; then
    printf "%s%s%s [%s]: " "${C_BOLD}" "${prompt}" "${C_RESET}" "${default}" > /dev/tty 2>/dev/null || true
    IFS= read -r ans < "${TTY_IN}" || ans=""
  fi
  ans="${ans:-$default}"
  printf -v "${varname}" '%s' "${ans}"
}

prompt_yn() {
  local prompt="$1" default="$2" ans=""
  if [[ -n "${TTY_IN}" ]]; then
    printf "%s%s%s [%s]: " "${C_BOLD}" "${prompt}" "${C_RESET}" "${default}" > /dev/tty 2>/dev/null || true
    IFS= read -r ans < "${TTY_IN}" || ans=""
  fi
  ans="${ans:-$default}"
  case "${ans,,}" in
    y|yes|1|true) return 0 ;;
    *) return 1 ;;
  esac
}

require_cmd() {
  command -v "$1" >/dev/null 2>&1
}

detect_distro() {
  if [[ -r /etc/os-release ]]; then
    # shellcheck disable=SC1091
    source /etc/os-release
    echo "${PRETTY_NAME:-${ID:-Linux}}"
  else
    uname -sr
  fi
}

detect_lan_ip() {
  local ip=""
  if require_cmd ip; then
    ip="$(ip -4 route get 1.1.1.1 2>/dev/null | awk '{for(i=1;i<=NF;i++) if($i=="src"){print $(i+1); exit}}' || true)"
  fi
  if [[ -z "${ip}" ]] && require_cmd hostname; then
    ip="$(hostname -I 2>/dev/null | awk '{for(i=1;i<=NF;i++) if($i ~ /^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)/){print $i; exit}}' || true)"
  fi
  echo "${ip}"
}

detect_tailscale_ip() {
  if require_cmd tailscale; then
    tailscale ip -4 2>/dev/null | head -n 1 || true
  fi
}

is_valid_port() {
  [[ "$1" =~ ^[0-9]+$ ]] && (( "$1" >= 1024 && "$1" <= 65535 ))
}

is_root() {
  [[ "$(id -u)" -eq 0 ]]
}

has_sudo() {
  require_cmd sudo && sudo -n true >/dev/null 2>&1
}

can_use_systemd_system() {
  [[ -d /run/systemd/system ]] && require_cmd systemctl
}

can_use_systemd_user() {
  ! is_root && require_cmd systemctl && systemctl --user show-environment >/dev/null 2>&1
}

ensure_uv() {
  export PATH="${HOME}/.local/bin:${HOME}/.cargo/bin:/usr/local/bin:${PATH}"
  if require_cmd uv; then
    ok "uv already installed: $(uv --version)"
    return 0
  fi
  info "Installing uv (standalone Python package & runtime manager)..."
  if require_cmd curl; then
    curl -LsSf https://astral.sh/uv/install.sh | sh
  elif require_cmd wget; then
    wget -qO- https://astral.sh/uv/install.sh | sh
  else
    err "Neither curl nor wget is installed. Please install curl and retry."
    exit 1
  fi
  export PATH="${HOME}/.local/bin:${HOME}/.cargo/bin:/usr/local/bin:${PATH}"
  if ! require_cmd uv; then
    err "uv installation finished but 'uv' was not found on PATH."
    exit 1
  fi
  ok "Installed uv: $(uv --version)"
}

setup_repo() {
  local target="$1"
  # If already inside an XIcolab checkout, allow reusing it
  if [[ -f "./pyproject.toml" && -d "./comfy_backend" && -z "${XICOLAB_INSTALL_DIR:-}" ]]; then
    INSTALL_DIR="$(pwd)"
    ok "Using current repository checkout: ${INSTALL_DIR}"
    return 0
  fi
  INSTALL_DIR="${target}"
  mkdir -p "$(dirname "${INSTALL_DIR}")"
  if [[ -d "${INSTALL_DIR}/.git" ]] && require_cmd git; then
    info "Updating existing XIcolab checkout at ${INSTALL_DIR}..."
    git -C "${INSTALL_DIR}" fetch --depth=1 origin "${REPO_BRANCH}" || true
    git -C "${INSTALL_DIR}" checkout -B "${REPO_BRANCH}" "origin/${REPO_BRANCH}" || true
    ok "Repository updated."
  elif [[ -f "${INSTALL_DIR}/pyproject.toml" && -d "${INSTALL_DIR}/comfy_backend" ]]; then
    ok "Using existing directory: ${INSTALL_DIR}"
  elif require_cmd git; then
    info "Cloning XIcolab (${REPO_BRANCH}) into ${INSTALL_DIR}..."
    git clone --depth=1 --branch "${REPO_BRANCH}" "${REPO_URL}" "${INSTALL_DIR}"
    ok "Repository cloned."
  else
    info "git not found; downloading tarball into ${INSTALL_DIR}..."
    local tmp_dir
    tmp_dir="$(mktemp -d)"
    trap 'rm -rf -- "${tmp_dir}"' RETURN
    if require_cmd curl; then
      curl -fsSL "${TARBALL_URL}" | tar -xz -C "${tmp_dir}"
    elif require_cmd wget; then
      wget -qO- "${TARBALL_URL}" | tar -xz -C "${tmp_dir}"
    else
      err "Install git or curl to fetch XIcolab."
      exit 1
    fi
    local extracted
    extracted="$(find "${tmp_dir}" -mindepth 1 -maxdepth 1 -type d | head -n 1)"
    rm -rf "${INSTALL_DIR}"
    mv "${extracted}" "${INSTALL_DIR}"
    ok "Source unpacked."
  fi
}

main() {
  printf "\n%s============================================================%s\n" "${C_GOLD}" "${C_RESET}"
  printf "%s  XIcolab Server — One-Click Linux Deployment Wizard%s\n" "${C_GOLD}${C_BOLD}" "${C_RESET}"
  printf "%s============================================================%s\n" "${C_GOLD}" "${C_RESET}"

  local distro arch current_user
  distro="$(detect_distro)"
  arch="$(uname -m)"
  current_user="$(id -un)"
  info "System: ${distro} (${arch}) | User: ${current_user} (uid=$(id -u))"

  local default_install_dir default_config_dir default_state_dir default_bin_dir
  if is_root; then
    default_install_dir="${XICOLAB_INSTALL_DIR:-/opt/xicolab}"
    default_config_dir="${XICOLAB_CONFIG_DIR:-/etc/xicolab}"
    default_state_dir="${XICOLAB_STATE_DIR:-/var/lib/xicolab}"
    default_bin_dir="/usr/local/bin"
  else
    default_install_dir="${XICOLAB_INSTALL_DIR:-${HOME}/.local/share/xicolab}"
    default_config_dir="${XICOLAB_CONFIG_DIR:-${HOME}/.config/xicolab}"
    default_state_dir="${XICOLAB_STATE_DIR:-${HOME}/.local/state/xicolab-comfy}"
    default_bin_dir="${HOME}/.local/bin"
  fi

  # 1. Install uv & fetch source
  ensure_uv
  setup_repo "${default_install_dir}"

  info "Syncing Python 3.12 runtime & dependencies via uv..."
  (cd "${INSTALL_DIR}" && uv python install 3.12 && uv sync --locked --python 3.12)
  local UV_BIN
  UV_BIN="$(command -v uv)"
  ok "Python environment ready."

  # 2. Interactive settings
  local lan_ip ts_ip
  lan_ip="$(detect_lan_ip)"
  ts_ip="$(detect_tailscale_ip)"

  local HOST="${XICOLAB_HOST:-}"
  local GOOGLE_CALLBACK="${XICOLAB_GOOGLE_CALLBACK:-}"
  local PORT="${XICOLAB_PORT:-8765}"
  local BROKER_PORT="${XICOLAB_BROKER_PORT:-8766}"
  local CALLBACK_PORT="${XICOLAB_CALLBACK_PORT:-8767}"
  local PUBLIC_ORIGIN=""

  if [[ -z "${HOST}" ]]; then
    printf "\n%sSelect network listen mode / 选择监听模式:%s\n" "${C_BOLD}" "${C_RESET}"
    printf "  1) Loopback only (127.0.0.1) — 本机 / WSL2 / SSH 转发\n"
    printf "  2) Private LAN IP${lan_ip:+ (${lan_ip})} — 局域网多设备直连\n"
    printf "  3) Tailscale IP${ts_ip:+ (${ts_ip})} — Tailscale 私有组网（推荐）\n"
    printf "  4) Public HTTPS Reverse Proxy (127.0.0.1 + Caddy/Nginx) — 公网域名反代\n"
    local mode_default="1"
    if [[ -n "${ts_ip}" ]]; then mode_default="3"; elif [[ -n "${lan_ip}" ]]; then mode_default="2"; fi
    local mode_choice
    prompt_val "Mode (1-4)" "${mode_default}" mode_choice
    case "${mode_choice}" in
      2)
        prompt_val "Private LAN IP to bind" "${lan_ip:-192.168.1.100}" HOST
        ;;
      3)
        prompt_val "Tailscale IPv4 to bind (100.64.0.0/10)" "${ts_ip:-100.64.0.1}" HOST
        ;;
      4)
        HOST="127.0.0.1"
        prompt_val "Public HTTPS origin (e.g. https://xicolab.example.com)" "https://xicolab.example.com" PUBLIC_ORIGIN
        PUBLIC_ORIGIN="${PUBLIC_ORIGIN%/}"
        GOOGLE_CALLBACK="${PUBLIC_ORIGIN}/google/callback"
        ;;
      *)
        HOST="127.0.0.1"
        ;;
    esac
  fi

  prompt_val "Control API & Web UI port / 控制端端口" "${PORT}" PORT
  if ! is_valid_port "${PORT}"; then
    err "Port must be between 1024 and 65535."
    exit 1
  fi
  BROKER_PORT="${XICOLAB_BROKER_PORT:-$((PORT + 1))}"
  CALLBACK_PORT="${XICOLAB_CALLBACK_PORT:-$((PORT + 2))}"
  if [[ -z "${GOOGLE_CALLBACK}" ]]; then
    GOOGLE_CALLBACK="http://127.0.0.1:${CALLBACK_PORT}/google/callback"
  fi

  # Drive OAuth JSON
  mkdir -p "${default_config_dir}" "${default_state_dir}" "${default_bin_dir}"
  chmod 700 "${default_config_dir}" "${default_state_dir}"

  local DRIVE_OAUTH="${XICOLAB_DRIVE_OAUTH_CONFIG:-}"
  local saved_oauth="${default_config_dir}/drive-client.json"
  if [[ -z "${DRIVE_OAUTH}" ]]; then
    if [[ -f "${saved_oauth}" ]]; then
      ok "Detected existing Drive OAuth file: ${saved_oauth}"
      DRIVE_OAUTH="${saved_oauth}"
    elif [[ -n "${TTY_IN}" ]]; then
      printf "\n%sGoogle Drive OAuth JSON (optional now; can add later in %s)%s\n" "${C_DIM}" "${saved_oauth}" "${C_RESET}"
      local oauth_input=""
      prompt_val "Path to client_secret_*.json (or Enter to skip)" "" oauth_input
      if [[ -n "${oauth_input}" ]]; then
        oauth_input="${oauth_input/#\~/$HOME}"
        if [[ -f "${oauth_input}" ]]; then
          cp -f "${oauth_input}" "${saved_oauth}"
          chmod 600 "${saved_oauth}"
          DRIVE_OAUTH="${saved_oauth}"
          ok "Copied Drive OAuth config to ${saved_oauth} (mode 0600)"
        else
          warn "File not found: ${oauth_input} (skipped; configure later and restart)"
        fi
      fi
    fi
  fi

  # Optional dev_mode (default off)
  local DEV_MODE="${XICOLAB_DEV_MODE:-0}"
  if [[ -n "${TTY_IN}" && -z "${XICOLAB_DEV_MODE:-}" ]]; then
    if prompt_yn "Enable ComfyUI core dev_mode (--dev-mode)? / 是否开启内核修改模式（默认否）" "n"; then
      DEV_MODE="1"
    else
      DEV_MODE="0"
    fi
  fi

  # Pairing token
  local PAIR_FILE="${default_state_dir}/pairing-secret.json"
  local PAIR_TOKEN="${XICOLAB_PAIR_TOKEN:-}"
  if [[ -f "${PAIR_FILE}" && -z "${PAIR_TOKEN}" ]]; then
    PAIR_TOKEN="$(cd "${INSTALL_DIR}" && "${UV_BIN}" run python -c "import json; print(json.load(open('${PAIR_FILE}'))['token'])" 2>/dev/null || true)"
    ok "Reusing existing pairing token from ${PAIR_FILE}"
  fi
  if [[ -z "${PAIR_TOKEN}" ]]; then
    PAIR_TOKEN="$(cd "${INSTALL_DIR}" && "${UV_BIN}" run python -c 'import secrets; print(secrets.token_urlsafe(36))')"
    umask 077
    printf '{"token":"%s"}\n' "${PAIR_TOKEN}" > "${PAIR_FILE}"
    chmod 600 "${PAIR_FILE}"
    ok "Generated new pairing token."
  elif [[ ! -f "${PAIR_FILE}" ]]; then
    umask 077
    printf '{"token":"%s"}\n' "${PAIR_TOKEN}" > "${PAIR_FILE}"
    chmod 600 "${PAIR_FILE}"
  fi

  # Write server.env
  local ENV_FILE="${default_config_dir}/server.env"
  umask 077
  cat > "${ENV_FILE}" <<EOF
XICOLAB_INSTALL_DIR=${INSTALL_DIR}
XICOLAB_STATE_DIR=${default_state_dir}
XICOLAB_HOST=${HOST}
XICOLAB_PORT=${PORT}
XICOLAB_BROKER_PORT=${BROKER_PORT}
XICOLAB_GOOGLE_CALLBACK=${GOOGLE_CALLBACK}
XICOLAB_DRIVE_OAUTH_CONFIG=${DRIVE_OAUTH}
XICOLAB_DEV_MODE=${DEV_MODE}
XICOLAB_UV_BIN=${UV_BIN}
XICOLAB_PUBLIC_ORIGIN=${PUBLIC_ORIGIN}
EOF
  chmod 600 "${ENV_FILE}"

  # Write runner wrapper
  local RUNNER="${default_config_dir}/run-server.sh"
  cat > "${RUNNER}" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
# shellcheck disable=SC1090
source "$1"
cd "${XICOLAB_INSTALL_DIR}"
ARGS=(
  --state "${XICOLAB_STATE_DIR}"
  --host "${XICOLAB_HOST}"
  --port "${XICOLAB_PORT}"
  --broker-port "${XICOLAB_BROKER_PORT}"
  --google-callback "${XICOLAB_GOOGLE_CALLBACK}"
)
if [[ -n "${XICOLAB_DRIVE_OAUTH_CONFIG:-}" && -f "${XICOLAB_DRIVE_OAUTH_CONFIG}" ]]; then
  ARGS+=(--drive-oauth-config "${XICOLAB_DRIVE_OAUTH_CONFIG}")
fi
if [[ "${XICOLAB_DEV_MODE:-0}" == "1" ]]; then
  ARGS+=(--dev-mode)
fi
exec "${XICOLAB_UV_BIN}" run --locked python -m comfy_backend serve "${ARGS[@]}"
EOF
  chmod 700 "${RUNNER}"

  # 3. Choose persistence strategy based on privileges & init system
  local SERVICE_MODE="background-pid"
  local PID_FILE="${default_state_dir}/server.pid"
  local LOG_FILE="${default_state_dir}/server.log"

  local use_sys_systemd=0
  if can_use_systemd_system; then
    if is_root; then
      use_sys_systemd=1
    elif has_sudo; then
      use_sys_systemd=1
    elif require_cmd sudo && [[ -n "${TTY_IN}" ]]; then
      if prompt_yn "Install as system systemd service (uses sudo)? / 是否安装为系统级 systemd 开机自启服务？" "y"; then
        use_sys_systemd=1
      fi
    fi
  fi

  if [[ "${use_sys_systemd}" == "1" ]]; then
    SERVICE_MODE="systemd-system"
    local unit_tmp
    unit_tmp="$(mktemp)"
    cat > "${unit_tmp}" <<EOF
[Unit]
Description=XIcolab ComfyUI Control Server
After=network-online.target tailscaled.service
Wants=network-online.target

[Service]
Type=simple
User=${current_user}
WorkingDirectory=${INSTALL_DIR}
ExecStart=${RUNNER} ${ENV_FILE}
Restart=on-failure
RestartSec=5
UMask=0077

[Install]
WantedBy=multi-user.target
EOF
    if is_root; then
      install -m 644 "${unit_tmp}" /etc/systemd/system/xicolab.service
      systemctl daemon-reload
      systemctl enable --now xicolab.service
      systemctl restart xicolab.service
    else
      sudo install -m 644 "${unit_tmp}" /etc/systemd/system/xicolab.service
      sudo systemctl daemon-reload
      sudo systemctl enable --now xicolab.service
      sudo systemctl restart xicolab.service
    fi
    rm -f "${unit_tmp}"
    ok "Started system systemd service: xicolab.service"
  elif can_use_systemd_user; then
    SERVICE_MODE="systemd-user"
    mkdir -p "${HOME}/.config/systemd/user"
    cat > "${HOME}/.config/systemd/user/xicolab.service" <<EOF
[Unit]
Description=XIcolab ComfyUI Control Server (User)
After=network-online.target

[Service]
Type=simple
WorkingDirectory=${INSTALL_DIR}
ExecStart=${RUNNER} ${ENV_FILE}
Restart=on-failure
RestartSec=5
UMask=0077

[Install]
WantedBy=default.target
EOF
    systemctl --user daemon-reload
    systemctl --user enable --now xicolab.service
    systemctl --user restart xicolab.service
    if require_cmd loginctl; then
      loginctl enable-linger "${current_user}" >/dev/null 2>&1 || true
    fi
    ok "Started user systemd service: systemctl --user status xicolab.service"
  else
    SERVICE_MODE="background-pid"
    if [[ -f "${PID_FILE}" ]]; then
      local old_pid
      old_pid="$(cat "${PID_FILE}" 2>/dev/null || true)"
      if [[ -n "${old_pid}" ]] && kill -0 "${old_pid}" 2>/dev/null; then
        kill "${old_pid}" 2>/dev/null || true
        sleep 1
      fi
    fi
    umask 077
    if require_cmd setsid; then
      setsid "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
    else
      nohup "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
    fi
    echo $! > "${PID_FILE}"
    ok "Started background daemon (PID $(cat "${PID_FILE}")), log: ${LOG_FILE}"
  fi

  printf 'XICOLAB_SERVICE_MODE=%s\n' "${SERVICE_MODE}" >> "${ENV_FILE}"

  # 4. Install xicolab-ctl helper
  local CTL_PATH="${default_bin_dir}/xicolab-ctl"
  cat > "${CTL_PATH}" <<EOF
#!/usr/bin/env bash
set -euo pipefail
ENV_FILE="${ENV_FILE}"
RUNNER="${RUNNER}"
# shellcheck disable=SC1090
source "\${ENV_FILE}"
PID_FILE="\${XICOLAB_STATE_DIR}/server.pid"
LOG_FILE="\${XICOLAB_STATE_DIR}/server.log"
PAIR_FILE="\${XICOLAB_STATE_DIR}/pairing-secret.json"

case "\${1:-status}" in
  start)
    case "\${XICOLAB_SERVICE_MODE}" in
      systemd-system) \$([[ \$(id -u) -eq 0 ]] || echo sudo) systemctl start xicolab.service ;;
      systemd-user)   systemctl --user start xicolab.service ;;
      *)
        if [[ -f "\${PID_FILE}" ]] && kill -0 "\$(cat "\${PID_FILE}")" 2>/dev/null; then
          echo "Already running (PID \$(cat "\${PID_FILE}"))."
        else
          nohup "\${RUNNER}" "\${ENV_FILE}" >> "\${LOG_FILE}" 2>&1 < /dev/null &
          echo \$! > "\${PID_FILE}"
          echo "Started (PID \$(cat "\${PID_FILE}"))."
        fi
        ;;
    esac
    ;;
  stop)
    case "\${XICOLAB_SERVICE_MODE}" in
      systemd-system) \$([[ \$(id -u) -eq 0 ]] || echo sudo) systemctl stop xicolab.service ;;
      systemd-user)   systemctl --user stop xicolab.service ;;
      *)
        if [[ -f "\${PID_FILE}" ]]; then
          kill "\$(cat "\${PID_FILE}")" 2>/dev/null || true
          rm -f "\${PID_FILE}"
        fi
        echo "Stopped."
        ;;
    esac
    ;;
  restart)
    "\$0" stop || true
    sleep 1
    "\$0" start
    ;;
  status)
    case "\${XICOLAB_SERVICE_MODE}" in
      systemd-system) systemctl status xicolab.service --no-pager ;;
      systemd-user)   systemctl --user status xicolab.service --no-pager ;;
      *)
        if [[ -f "\${PID_FILE}" ]] && kill -0 "\$(cat "\${PID_FILE}")" 2>/dev/null; then
          echo "XIcolab running (PID \$(cat "\${PID_FILE}")) on http://\${XICOLAB_HOST}:\${XICOLAB_PORT}/"
        else
          echo "XIcolab is not running."
          exit 1
        fi
        ;;
    esac
    ;;
  logs)
    case "\${XICOLAB_SERVICE_MODE}" in
      systemd-system) journalctl -u xicolab.service -n 100 -f ;;
      systemd-user)   journalctl --user -u xicolab.service -n 100 -f ;;
      *)              tail -n 100 -f "\${LOG_FILE}" ;;
    esac
    ;;
  urls)
    echo "Bind URL: http://\${XICOLAB_HOST}:\${XICOLAB_PORT}/"
    [[ -n "\${XICOLAB_PUBLIC_ORIGIN:-}" ]] && echo "Public:   \${XICOLAB_PUBLIC_ORIGIN}/"
    ;;
  token)
    "\${XICOLAB_UV_BIN}" run --project "\${XICOLAB_INSTALL_DIR}" python -c "import json; print(json.load(open('\${PAIR_FILE}'))['token'])"
    ;;
  uninstall)
    "\$0" stop || true
    if [[ "\${XICOLAB_SERVICE_MODE}" == "systemd-system" ]]; then
      \$([[ \$(id -u) -eq 0 ]] || echo sudo) systemctl disable xicolab.service || true
      \$([[ \$(id -u) -eq 0 ]] || echo sudo) rm -f /etc/systemd/system/xicolab.service
      \$([[ \$(id -u) -eq 0 ]] || echo sudo) systemctl daemon-reload || true
    elif [[ "\${XICOLAB_SERVICE_MODE}" == "systemd-user" ]]; then
      systemctl --user disable xicolab.service || true
      rm -f "\${HOME}/.config/systemd/user/xicolab.service"
      systemctl --user daemon-reload || true
    fi
    echo "Service removed. State files preserved at: \${XICOLAB_STATE_DIR}"
    ;;
  *)
    echo "Usage: xicolab-ctl {start|stop|restart|status|logs|urls|token|uninstall}"
    exit 1
    ;;
esac
EOF
  chmod 755 "${CTL_PATH}"

  # 5. Wait for /v1/ping readiness
  info "Waiting for XIcolab controller to respond on http://${HOST}:${PORT}/v1/ping ..."
  local ready=0
  for _ in $(seq 1 20); do
    if require_cmd curl && curl -fsS --max-time 2 -H "Authorization: Bearer ${PAIR_TOKEN}" "http://${HOST}:${PORT}/v1/ping" >/dev/null 2>&1; then
      ready=1
      break
    fi
    sleep 0.75
  done

  printf "\n%s============================================================%s\n" "${C_GREEN}" "${C_RESET}"
  if [[ "${ready}" == "1" ]]; then
    printf "%s  XIcolab Controller is LIVE! / 控制端已成功启动%s\n" "${C_GREEN}${C_BOLD}" "${C_RESET}"
  else
    printf "%s  XIcolab Controller installed (still starting or check logs)%s\n" "${C_GOLD}${C_BOLD}" "${C_RESET}"
  fi
  printf "%s============================================================%s\n" "${C_GREEN}" "${C_RESET}"
  printf "  Service Mode : %s\n" "${SERVICE_MODE}"
  printf "  Install Dir  : %s\n" "${INSTALL_DIR}"
  printf "  State Dir    : %s\n" "${default_state_dir}"
  printf "  Primary URL  : %shttp://%s:%s/%s\n" "${C_CYAN}${C_BOLD}" "${HOST}" "${PORT}" "${C_RESET}"
  if [[ "${HOST}" == "127.0.0.1" && -n "${PUBLIC_ORIGIN}" ]]; then
    printf "  Public HTTPS : %s%s/%s (configure Caddy/Nginx -> 127.0.0.1:%s)\n" "${C_CYAN}${C_BOLD}" "${PUBLIC_ORIGIN}" "${C_RESET}" "${PORT}"
  fi
  if [[ -n "${ts_ip}" && "${HOST}" == "${ts_ip}" ]]; then
    printf "  Tailscale    : %shttp://%s:%s/%s\n" "${C_CYAN}" "${ts_ip}" "${PORT}" "${C_RESET}"
  elif [[ -n "${lan_ip}" && "${HOST}" == "${lan_ip}" ]]; then
    printf "  Private LAN  : %shttp://%s:%s/%s\n" "${C_CYAN}" "${lan_ip}" "${PORT}" "${C_RESET}"
  fi
  printf "  Pairing Token: %s%s%s\n" "${C_GOLD}${C_BOLD}" "${PAIR_TOKEN}" "${C_RESET}"
  if [[ -z "${DRIVE_OAUTH}" ]]; then
    printf "  %sNext step:%s Place Google Drive OAuth JSON at %s and run: %s restart\n" "${C_GOLD}" "${C_RESET}" "${saved_oauth}" "${CTL_PATH}"
  fi
  printf "  Manage CLI   : %s {status|logs|restart|stop|urls|token|uninstall}\n" "${CTL_PATH}"
  printf "%s============================================================%s\n\n" "${C_GREEN}" "${C_RESET}"
}

main "$@"
