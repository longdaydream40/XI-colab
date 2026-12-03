#!/usr/bin/env bash
# XIcolab One-Line Linux Server Installer & Service Manager
# Usage:
#   curl -fsSL https://raw.githubusercontent.com/longdaydream40/XI-colab/main/scripts/install-server.sh | bash
#   bash scripts/install-server.sh
set -euo pipefail

if (( BASH_VERSINFO[0] < 4 )); then
  printf '[ERROR ] Bash 4+ is required (found %s). On Alpine, install bash first: apk add --no-cache bash curl\n' "${BASH_VERSION:-unknown}" >&2
  exit 1
fi

REPO_URL="${XICOLAB_REPO_URL:-https://github.com/longdaydream40/XI-colab.git}"
REPO_BRANCH="${XICOLAB_REPO_BRANCH:-main}"
REPO_BASE="${REPO_URL%.git}"
REPO_BASE="${REPO_BASE%/}"
TARBALL_URL="${XICOLAB_TARBALL_URL:-${REPO_BASE}/archive/refs/heads/${REPO_BRANCH}.tar.gz}"
NONINTERACTIVE="${XICOLAB_NONINTERACTIVE:-0}"

CLEANUP_PATHS=()
cleanup() {
  local p
  for p in "${CLEANUP_PATHS[@]+"${CLEANUP_PATHS[@]}"}"; do
    [[ -n "${p}" ]] && rm -rf -- "${p}"
  done
}
trap cleanup EXIT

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
TTY_OUT=""
if [[ "${NONINTERACTIVE}" != "1" ]]; then
  if (: < /dev/tty && : > /dev/tty) 2>/dev/null; then
    TTY_IN="/dev/tty"
    TTY_OUT="/dev/tty"
  elif [[ -t 0 ]]; then
    TTY_IN="stdin"
    TTY_OUT="stderr"
  fi
fi

prompt_val() {
  local prompt="$1" default="$2" varname="$3" ans=""
  if [[ -n "${TTY_IN}" ]]; then
    if [[ "${TTY_OUT}" == "/dev/tty" ]]; then
      printf "%s%s%s [%s]: " "${C_BOLD}" "${prompt}" "${C_RESET}" "${default}" > /dev/tty 2>/dev/null || true
    else
      printf "%s%s%s [%s]: " "${C_BOLD}" "${prompt}" "${C_RESET}" "${default}" >&2
    fi
    if [[ "${TTY_IN}" == "/dev/tty" ]]; then
      IFS= read -r ans < /dev/tty || ans=""
    else
      IFS= read -r ans || ans=""
    fi
  fi
  ans="${ans:-$default}"
  printf -v "${varname}" '%s' "${ans}"
}

prompt_yn() {
  local prompt="$1" default="$2" ans=""
  if [[ -n "${TTY_IN}" ]]; then
    if [[ "${TTY_OUT}" == "/dev/tty" ]]; then
      printf "%s%s%s [%s]: " "${C_BOLD}" "${prompt}" "${C_RESET}" "${default}" > /dev/tty 2>/dev/null || true
    else
      printf "%s%s%s [%s]: " "${C_BOLD}" "${prompt}" "${C_RESET}" "${default}" >&2
    fi
    if [[ "${TTY_IN}" == "/dev/tty" ]]; then
      IFS= read -r ans < /dev/tty || ans=""
    else
      IFS= read -r ans || ans=""
    fi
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
  [[ "$1" =~ ^[0-9]+$ ]] && (( 10#$1 >= 1024 && 10#$1 <= 65535 ))
}

is_valid_pair_token() {
  [[ "$1" =~ ^[A-Za-z0-9_-]{32,128}$ ]]
}

is_root() {
  [[ "$(id -u)" -eq 0 ]]
}

run_root() {
  if is_root; then
    "$@"
  else
    sudo "$@"
  fi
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

ensure_service_user() {
  local user="$1"
  local nologin="/usr/sbin/nologin"
  [[ -x "${nologin}" ]] || nologin="/sbin/nologin"
  [[ -x "${nologin}" ]] || nologin="/bin/false"

  if ! id -u "${user}" >/dev/null 2>&1; then
    if require_cmd useradd; then
      if require_cmd groupadd && ! getent group "${user}" >/dev/null 2>&1; then
        groupadd --system "${user}" 2>/dev/null || true
      fi
      if getent group "${user}" >/dev/null 2>&1; then
        useradd --system --no-create-home --gid "${user}" --shell "${nologin}" "${user}"
      else
        useradd --system --no-create-home --user-group --shell "${nologin}" "${user}"
      fi
    elif require_cmd adduser; then
      if require_cmd addgroup && ! getent group "${user}" >/dev/null 2>&1; then
        addgroup -S "${user}" 2>/dev/null || true
      fi
      if getent group "${user}" >/dev/null 2>&1; then
        adduser -S -D -H -G "${user}" -s "${nologin}" "${user}"
      else
        adduser -S -D -H -s "${nologin}" "${user}"
      fi
    else
      err "Cannot create system user '${user}': neither useradd nor adduser is available."
      exit 1
    fi
    ok "Created unprivileged system user: ${user}"
  fi
}

can_user_read_path() {
  local user="$1" path="$2"
  if require_cmd runuser; then
    runuser -u "${user}" -- test -r "${path}" 2>/dev/null
  elif require_cmd su; then
    su -s /bin/sh "${user}" -c 'test -r "$1"' -- _ "${path}" 2>/dev/null
  else
    return 1
  fi
}

can_user_exec_path() {
  local user="$1" path="$2"
  if require_cmd runuser; then
    runuser -u "${user}" -- test -x "${path}" 2>/dev/null
  elif require_cmd su; then
    su -s /bin/sh "${user}" -c 'test -x "$1"' -- _ "${path}" 2>/dev/null
  else
    return 1
  fi
}

ensure_uv() {
  export PATH="/usr/local/bin:${HOME}/.local/bin:${HOME}/.cargo/bin:${PATH}"
  if require_cmd uv; then
    ok "uv already installed: $(uv --version)"
  else
    info "Installing uv (standalone Python package & runtime manager)..."
    if require_cmd curl; then
      if is_root; then
        curl -LsSf https://astral.sh/uv/install.sh | env UV_INSTALL_DIR="/usr/local/bin" sh
      else
        curl -LsSf https://astral.sh/uv/install.sh | sh
      fi
    elif require_cmd wget; then
      if is_root; then
        wget -qO- https://astral.sh/uv/install.sh | env UV_INSTALL_DIR="/usr/local/bin" sh
      else
        wget -qO- https://astral.sh/uv/install.sh | sh
      fi
    else
      err "Neither curl nor wget is installed. Please install curl and retry."
      exit 1
    fi
    export PATH="/usr/local/bin:${HOME}/.local/bin:${HOME}/.cargo/bin:${PATH}"
    if ! require_cmd uv; then
      err "uv installation finished but 'uv' was not found on PATH."
      exit 1
    fi
    ok "Installed uv: $(uv --version)"
  fi

  UV_BIN="$(command -v uv)"
  if is_root && [[ "${UV_BIN}" != /usr/bin/* && "${UV_BIN}" != /usr/local/bin/* ]]; then
    install -m 755 "${UV_BIN}" /usr/local/bin/uv
    UV_BIN="/usr/local/bin/uv"
  fi
}

setup_repo() {
  local target="$1"
  local svc_user="${2:-}"
  # If already inside an XIcolab checkout, reuse it only when readable by service user
  if [[ -f "./pyproject.toml" && -d "./comfy_backend" && -z "${XICOLAB_INSTALL_DIR:-}" ]]; then
    local cwd
    cwd="$(pwd)"
    if ! is_root || can_user_read_path "${svc_user}" "${cwd}/pyproject.toml"; then
      INSTALL_DIR="${cwd}"
      ok "Using current repository checkout: ${INSTALL_DIR}"
      return 0
    else
      warn "Current checkout ${cwd} is not traversable by '${svc_user}'; installing into ${target} instead."
    fi
  fi
  INSTALL_DIR="${target}"
  mkdir -p "$(dirname "${INSTALL_DIR}")"
  if [[ -d "${INSTALL_DIR}/.git" ]] && require_cmd git; then
    info "Updating existing XIcolab checkout at ${INSTALL_DIR}..."
    if git -C "${INSTALL_DIR}" fetch --depth=1 origin "${REPO_BRANCH}" \
      && git -C "${INSTALL_DIR}" checkout -B "${REPO_BRANCH}" "origin/${REPO_BRANCH}"; then
      ok "Repository updated."
    else
      warn "Could not update existing git checkout at ${INSTALL_DIR}; keeping current files."
    fi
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
    CLEANUP_PATHS+=("${tmp_dir}")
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
    if [[ -z "${extracted}" || ! -d "${extracted}" ]]; then
      err "Downloaded tarball did not contain an extracted directory."
      exit 1
    fi
    rm -rf -- "${INSTALL_DIR}"
    mv -- "${extracted}" "${INSTALL_DIR}"
    ok "Source unpacked."
  fi
}

read_pair_token() {
  local pair_file="$1"
  "${INSTALL_DIR}/.venv/bin/python" -c '
import json, sys
with open(sys.argv[1], encoding="utf-8") as f:
    data = json.load(f)
tok = data.get("token", "") if isinstance(data, dict) else ""
if isinstance(tok, str):
    print(tok)
' "${pair_file}" 2>/dev/null || true
}

write_pair_token() {
  local pair_file="$1" token="$2"
  (
    umask 077
    printf '%s' "${token}" | "${INSTALL_DIR}/.venv/bin/python" -c '
import json, os, sys
path = sys.argv[1]
token = sys.stdin.read()
fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
with os.fdopen(fd, "w", encoding="utf-8") as f:
    f.write(json.dumps({"token": token}) + "\n")
' "${pair_file}"
  )
  chmod 600 "${pair_file}"
}

main() {
  if is_root; then
    export PATH="/usr/sbin:/sbin:${PATH}"
  fi
  printf "\n%s============================================================%s\n" "${C_GOLD}" "${C_RESET}"
  printf "%s  XIcolab Server — One-Click Linux Deployment Wizard%s\n" "${C_GOLD}${C_BOLD}" "${C_RESET}"
  printf "%s============================================================%s\n" "${C_GOLD}" "${C_RESET}"

  local distro arch current_user service_user service_group
  distro="$(detect_distro)"
  arch="$(uname -m)"
  current_user="$(id -un)"
  info "System: ${distro} (${arch}) | User: ${current_user} (uid=$(id -u))"

  local default_install_dir default_config_dir default_state_dir default_bin_dir
  if is_root; then
    service_user="xicolab"
    ensure_service_user "${service_user}"
    service_group="${service_user}"
    if ! getent group "${service_group}" >/dev/null 2>&1; then
      service_group="$(id -gn "${service_user}")"
    fi
    default_install_dir="${XICOLAB_INSTALL_DIR:-/opt/xicolab}"
    default_config_dir="${XICOLAB_CONFIG_DIR:-/etc/xicolab}"
    default_state_dir="${XICOLAB_STATE_DIR:-/var/lib/xicolab}"
    default_bin_dir="/usr/local/bin"
  else
    service_user="${current_user}"
    service_group="$(id -gn "${current_user}")"
    default_install_dir="${XICOLAB_INSTALL_DIR:-${HOME}/.local/share/xicolab}"
    default_config_dir="${XICOLAB_CONFIG_DIR:-${HOME}/.config/xicolab}"
    default_state_dir="${XICOLAB_STATE_DIR:-${HOME}/.local/state/xicolab-comfy}"
    default_bin_dir="${HOME}/.local/bin"
  fi

  # Validate user-supplied pairing token upfront if provided
  local PAIR_TOKEN="${XICOLAB_PAIR_TOKEN:-}"
  if [[ -n "${PAIR_TOKEN}" ]] && ! is_valid_pair_token "${PAIR_TOKEN}"; then
    err "XICOLAB_PAIR_TOKEN must be 32-128 characters matching [A-Za-z0-9_-]."
    exit 1
  fi

  # Prepare directories
  mkdir -p "${default_config_dir}" "${default_state_dir}" "${default_bin_dir}"
  if is_root; then
    chmod 750 "${default_config_dir}"
    chmod 700 "${default_state_dir}"
  else
    chmod 700 "${default_config_dir}" "${default_state_dir}"
  fi

  # 1. Install uv & fetch source
  local UV_BIN=""
  ensure_uv
  setup_repo "${default_install_dir}" "${service_user}"

  local UV_PYTHON_DIR=""
  if is_root; then
    # Keep managed Python & .venv strictly root-owned (read-only to xicolab) to prevent LPE
    UV_PYTHON_DIR="${INSTALL_DIR}/.uv-python"
    export UV_PYTHON_INSTALL_DIR="${UV_PYTHON_DIR}"
    export UV_PYTHON_PREFERENCE="only-managed"
    local root_uv_cache
    root_uv_cache="$(mktemp -d)"
    CLEANUP_PATHS+=("${root_uv_cache}")
    export UV_CACHE_DIR="${root_uv_cache}"
    if [[ -e "${INSTALL_DIR}/.venv/bin/python" ]]; then
      local existing_py
      existing_py="$(readlink -f "${INSTALL_DIR}/.venv/bin/python" 2>/dev/null || true)"
      if [[ -z "${existing_py}" || "${existing_py}" != "${UV_PYTHON_DIR}"/* ]]; then
        info "Rebuilding .venv to use root-managed Python under ${UV_PYTHON_DIR}..."
        rm -rf -- "${INSTALL_DIR}/.venv"
      fi
    fi
  else
    export UV_CACHE_DIR="${default_state_dir}/.uv-cache"
  fi

  info "Syncing Python 3.12 runtime & dependencies via uv..."
  (cd "${INSTALL_DIR}" && "${UV_BIN}" python install 3.12 && "${UV_BIN}" sync --locked --python 3.12)
  if is_root; then
    chown -R root:root "${UV_PYTHON_DIR}" "${INSTALL_DIR}/.venv"
    chmod -R a+rX "${INSTALL_DIR}"
    if ! can_user_exec_path "${service_user}" "${INSTALL_DIR}/.venv/bin/python"; then
      err "Service user '${service_user}' cannot traverse or execute '${INSTALL_DIR}/.venv/bin/python'. Check parent directory permissions or set XICOLAB_INSTALL_DIR=/opt/xicolab."
      exit 1
    fi
  fi
  ok "Python environment ready."

  # 2. Interactive settings
  local lan_ip ts_ip
  lan_ip="$(detect_lan_ip)"
  ts_ip="$(detect_tailscale_ip)"

  local HOST="${XICOLAB_HOST:-}"
  local GOOGLE_CALLBACK="${XICOLAB_GOOGLE_CALLBACK:-}"
  local PORT="${XICOLAB_PORT:-8765}"
  local BROKER_PORT=""
  local CALLBACK_PORT=""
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
  PORT="$((10#${PORT}))"
  if [[ -z "${XICOLAB_BROKER_PORT:-}" ]] && (( PORT + 1 > 65535 )); then
    err "Port must be <= 65534 when auto-deriving broker port (or set XICOLAB_BROKER_PORT)."
    exit 1
  fi
  if [[ -z "${XICOLAB_CALLBACK_PORT:-}" ]] && (( PORT + 2 > 65535 )); then
    err "Port must be <= 65533 when auto-deriving callback port (or set XICOLAB_CALLBACK_PORT)."
    exit 1
  fi
  BROKER_PORT="${XICOLAB_BROKER_PORT:-$((PORT + 1))}"
  CALLBACK_PORT="${XICOLAB_CALLBACK_PORT:-$((PORT + 2))}"
  if ! is_valid_port "${BROKER_PORT}"; then
    err "Broker port must be between 1024 and 65535 (got: ${BROKER_PORT})."
    exit 1
  fi
  if ! is_valid_port "${CALLBACK_PORT}"; then
    err "Callback port must be between 1024 and 65535 (got: ${CALLBACK_PORT})."
    exit 1
  fi
  BROKER_PORT="$((10#${BROKER_PORT}))"
  CALLBACK_PORT="$((10#${CALLBACK_PORT}))"
  if [[ "${BROKER_PORT}" == "${PORT}" || "${CALLBACK_PORT}" == "${PORT}" || "${BROKER_PORT}" == "${CALLBACK_PORT}" ]]; then
    err "Control (${PORT}), broker (${BROKER_PORT}), and callback (${CALLBACK_PORT}) ports must be distinct."
    exit 1
  fi
  if [[ -z "${GOOGLE_CALLBACK}" ]]; then
    GOOGLE_CALLBACK="http://127.0.0.1:${CALLBACK_PORT}/google/callback"
  fi

  # Drive OAuth JSON
  local DRIVE_OAUTH="${XICOLAB_DRIVE_OAUTH_CONFIG:-}"
  local saved_oauth="${default_config_dir}/drive-client.json"
  if [[ -n "${DRIVE_OAUTH}" && ! -f "${DRIVE_OAUTH}" ]]; then
    warn "XICOLAB_DRIVE_OAUTH_CONFIG file not found: ${DRIVE_OAUTH} (falling back to ${saved_oauth})"
    DRIVE_OAUTH=""
  fi
  if [[ -n "${DRIVE_OAUTH}" && -f "${DRIVE_OAUTH}" ]] && is_root && [[ "${DRIVE_OAUTH}" != "${saved_oauth}" ]]; then
    (
      umask 077
      cp -f -- "${DRIVE_OAUTH}" "${saved_oauth}"
    )
    DRIVE_OAUTH="${saved_oauth}"
    ok "Copied Drive OAuth config to ${saved_oauth}"
  elif [[ -z "${DRIVE_OAUTH}" ]]; then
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
          (
            umask 077
            cp -f -- "${oauth_input}" "${saved_oauth}"
          )
          chmod 600 "${saved_oauth}"
          DRIVE_OAUTH="${saved_oauth}"
          ok "Copied Drive OAuth config to ${saved_oauth}"
        else
          warn "File not found: ${oauth_input} (skipped; configure later and restart)"
        fi
      fi
    fi
  fi
  local HAS_DRIVE_OAUTH=0
  if [[ -n "${DRIVE_OAUTH}" && -f "${DRIVE_OAUTH}" ]]; then
    HAS_DRIVE_OAUTH=1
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
  if [[ -f "${PAIR_FILE}" && -z "${PAIR_TOKEN}" ]]; then
    local existing_token
    existing_token="$(read_pair_token "${PAIR_FILE}")"
    if [[ -n "${existing_token}" ]] && is_valid_pair_token "${existing_token}"; then
      PAIR_TOKEN="${existing_token}"
      ok "Reusing existing pairing token from ${PAIR_FILE}"
    else
      warn "Existing ${PAIR_FILE} could not be parsed or contained an invalid token; generating a new token."
    fi
  fi
  if [[ -z "${PAIR_TOKEN}" ]]; then
    PAIR_TOKEN="$("${INSTALL_DIR}/.venv/bin/python" -c 'import secrets; print(secrets.token_urlsafe(36))')"
    write_pair_token "${PAIR_FILE}" "${PAIR_TOKEN}"
    ok "Generated new pairing token."
  elif [[ -n "${XICOLAB_PAIR_TOKEN:-}" || ! -f "${PAIR_FILE}" ]]; then
    write_pair_token "${PAIR_FILE}" "${PAIR_TOKEN}"
    ok "Saved pairing token to ${PAIR_FILE}."
  fi

  # Determine persistence strategy before writing server.env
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
  elif can_use_systemd_user; then
    SERVICE_MODE="systemd-user"
  else
    SERVICE_MODE="background-pid"
  fi

  # If root in background-pid mode without runuser or su, truthfully fall back to root
  if is_root && [[ "${SERVICE_MODE}" == "background-pid" && "${service_user}" != "root" ]] && ! require_cmd runuser && ! require_cmd su; then
    warn "Neither runuser nor su is available for background-pid mode; falling back to running as root."
    service_user="root"
    service_group="$(id -gn root)"
  fi

  # Write server.env with strict Bash shell escaping (sourced by run-server.sh and xicolab-ctl, not systemd EnvironmentFile)
  local ENV_FILE="${default_config_dir}/server.env"
  (
    umask 077
    {
      printf '# Bash-sourced configuration for run-server.sh and xicolab-ctl (not systemd EnvironmentFile= syntax)\n'
      printf '%s=%q\n' "XICOLAB_INSTALL_DIR" "${INSTALL_DIR}"
      printf '%s=%q\n' "XICOLAB_STATE_DIR" "${default_state_dir}"
      printf '%s=%q\n' "XICOLAB_HOST" "${HOST}"
      printf '%s=%q\n' "XICOLAB_PORT" "${PORT}"
      printf '%s=%q\n' "XICOLAB_BROKER_PORT" "${BROKER_PORT}"
      printf '%s=%q\n' "XICOLAB_GOOGLE_CALLBACK" "${GOOGLE_CALLBACK}"
      printf '%s=%q\n' "XICOLAB_DRIVE_OAUTH_CONFIG" "${DRIVE_OAUTH:-${saved_oauth}}"
      printf '%s=%q\n' "XICOLAB_DEV_MODE" "${DEV_MODE}"
      printf '%s=%q\n' "XICOLAB_UV_BIN" "${UV_BIN}"
      printf '%s=%q\n' "XICOLAB_UV_PYTHON_DIR" "${UV_PYTHON_DIR}"
      printf '%s=%q\n' "XICOLAB_PUBLIC_ORIGIN" "${PUBLIC_ORIGIN}"
      printf '%s=%q\n' "XICOLAB_SERVICE_MODE" "${SERVICE_MODE}"
      printf '%s=%q\n' "XICOLAB_SERVICE_USER" "${service_user}"
      printf '%s=%q\n' "XICOLAB_SERVICE_GROUP" "${service_group}"
    } > "${ENV_FILE}"
  )

  # Write runner wrapper
  local RUNNER="${default_config_dir}/run-server.sh"
  (
    umask 077
    cat > "${RUNNER}" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
# shellcheck disable=SC1090
source "$1"
export HOME="${XICOLAB_STATE_DIR}"
export XDG_CACHE_HOME="${XICOLAB_STATE_DIR}/.cache"
export XDG_DATA_HOME="${XICOLAB_STATE_DIR}/.local/share"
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
else
  unset XICOLAB_DRIVE_OAUTH_CONFIG
fi
if [[ "${XICOLAB_DEV_MODE:-0}" == "1" ]]; then
  ARGS+=(--dev-mode)
else
  unset XICOLAB_DEV_MODE
fi
exec "${XICOLAB_INSTALL_DIR}/.venv/bin/python" -m comfy_backend serve "${ARGS[@]}"
EOF
  )

  # Stop any live service BEFORE migrating ownership so old root writes cannot recreate root-owned state files
  if [[ "${SERVICE_MODE}" == "systemd-system" ]] && can_use_systemd_system && systemctl is-active --quiet xicolab.service 2>/dev/null; then
    run_root systemctl stop xicolab.service || true
  elif [[ "${SERVICE_MODE}" == "background-pid" && -f "${PID_FILE}" ]]; then
    local prev_pid
    prev_pid="$(cat "${PID_FILE}" 2>/dev/null || true)"
    if [[ -n "${prev_pid}" ]] && kill -0 "${prev_pid}" 2>/dev/null; then
      kill "${prev_pid}" 2>/dev/null || true
      for _ in $(seq 1 50); do
        kill -0 "${prev_pid}" 2>/dev/null || break
        sleep 0.1
      done
    fi
  fi

  # Enforce least-privilege ownership:
  # - /etc/xicolab (config & runner) stays root:<group> read/exec-only (prevents xicolab -> root LPE via xicolab-ctl)
  # - /var/lib/xicolab (runtime state) is owned by <service_user>:<service_group> mode 0700
  if is_root; then
    chown root:"${service_group}" "${default_config_dir}"
    chmod 750 "${default_config_dir}"
    chown root:"${service_group}" "${ENV_FILE}"
    chmod 640 "${ENV_FILE}"
    chown root:"${service_group}" "${RUNNER}"
    chmod 750 "${RUNNER}"
    if [[ -f "${saved_oauth}" ]]; then
      chown root:"${service_group}" "${saved_oauth}"
      chmod 640 "${saved_oauth}"
    fi
    chown -R "${service_user}:${service_group}" "${default_state_dir}"
    chmod 700 "${default_state_dir}"
  else
    chmod 600 "${ENV_FILE}"
    chmod 700 "${RUNNER}"
  fi

  # 3. Configure and start service
  if [[ "${SERVICE_MODE}" == "systemd-system" ]]; then
    local unit_tmp
    unit_tmp="$(mktemp)"
    CLEANUP_PATHS+=("${unit_tmp}")
    cat > "${unit_tmp}" <<EOF
[Unit]
Description=XIcolab ComfyUI Control Server
After=network-online.target tailscaled.service
Wants=network-online.target

[Service]
Type=simple
User=${service_user}
Group=${service_group}
WorkingDirectory=${INSTALL_DIR}
ExecStart="${RUNNER}" "${ENV_FILE}"
Restart=on-failure
RestartSec=5
UMask=0077
NoNewPrivileges=true
ProtectSystem=strict
PrivateTmp=true
CapabilityBoundingSet=
RestrictSUIDSGID=true
ReadWritePaths="${default_state_dir}"

[Install]
WantedBy=multi-user.target
EOF
    run_root install -m 644 "${unit_tmp}" /etc/systemd/system/xicolab.service
    run_root systemctl daemon-reload
    run_root systemctl enable xicolab.service
    run_root systemctl restart xicolab.service
    ok "Started system systemd service: xicolab.service (user: ${service_user})"
  elif [[ "${SERVICE_MODE}" == "systemd-user" ]]; then
    mkdir -p "${HOME}/.config/systemd/user"
    cat > "${HOME}/.config/systemd/user/xicolab.service" <<EOF
[Unit]
Description=XIcolab ComfyUI Control Server (User)
After=network-online.target

[Service]
Type=simple
WorkingDirectory=${INSTALL_DIR}
ExecStart="${RUNNER}" "${ENV_FILE}"
Restart=on-failure
RestartSec=5
UMask=0077
NoNewPrivileges=true

[Install]
WantedBy=default.target
EOF
    systemctl --user daemon-reload
    systemctl --user enable xicolab.service
    systemctl --user restart xicolab.service
    if require_cmd loginctl; then
      loginctl enable-linger "${current_user}" >/dev/null 2>&1 || true
    fi
    ok "Started user systemd service: systemctl --user status xicolab.service"
  else
    if [[ -f "${PID_FILE}" ]]; then
      local old_pid
      old_pid="$(cat "${PID_FILE}" 2>/dev/null || true)"
      if [[ -n "${old_pid}" ]] && kill -0 "${old_pid}" 2>/dev/null; then
        kill "${old_pid}" 2>/dev/null || true
        sleep 1
      fi
    fi
    (
      umask 077
      if is_root && [[ "${service_user}" != "root" ]] && require_cmd runuser; then
        touch "${LOG_FILE}"
        chown "${service_user}:${service_group}" "${LOG_FILE}"
        if require_cmd setsid; then
          setsid runuser -u "${service_user}" -- "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
        else
          nohup runuser -u "${service_user}" -- "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
        fi
      elif is_root && [[ "${service_user}" != "root" ]] && require_cmd su; then
        touch "${LOG_FILE}"
        chown "${service_user}:${service_group}" "${LOG_FILE}"
        if require_cmd setsid; then
          setsid su -s /bin/sh "${service_user}" -c 'exec "$1" "$2"' -- _ "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
        else
          nohup su -s /bin/sh "${service_user}" -c 'exec "$1" "$2"' -- _ "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
        fi
      elif require_cmd setsid; then
        setsid "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
      else
        nohup "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
      fi
      echo $! > "${PID_FILE}"
    )
    if is_root; then
      chown "${service_user}:${service_group}" "${PID_FILE}" "${LOG_FILE}" 2>/dev/null || true
    fi
    ok "Started background daemon (PID $(cat "${PID_FILE}")), log: ${LOG_FILE}"
  fi

  # 4. Install xicolab-ctl helper
  local CTL_PATH="${default_bin_dir}/xicolab-ctl"
  {
    printf '#!/usr/bin/env bash\nset -euo pipefail\n'
    printf 'ENV_FILE=%q\n' "${ENV_FILE}"
    printf 'RUNNER=%q\n' "${RUNNER}"
    cat <<'EOF'
# shellcheck disable=SC1090
source "${ENV_FILE}"
PID_FILE="${XICOLAB_STATE_DIR}/server.pid"
LOG_FILE="${XICOLAB_STATE_DIR}/server.log"
PAIR_FILE="${XICOLAB_STATE_DIR}/pairing-secret.json"

run_root() {
  if [[ "$(id -u)" -eq 0 ]]; then
    "$@"
  else
    sudo "$@"
  fi
}

case "${1:-status}" in
  start)
    case "${XICOLAB_SERVICE_MODE}" in
      systemd-system) run_root systemctl start xicolab.service ;;
      systemd-user)   systemctl --user start xicolab.service ;;
      *)
        if [[ -f "${PID_FILE}" ]] && kill -0 "$(cat "${PID_FILE}")" 2>/dev/null; then
          echo "Already running (PID $(cat "${PID_FILE}"))."
        else
          (
            umask 077
            if [[ "$(id -u)" -eq 0 && -n "${XICOLAB_SERVICE_USER:-}" && "${XICOLAB_SERVICE_USER}" != "root" ]] && command -v runuser >/dev/null 2>&1; then
              touch "${LOG_FILE}"
              chown "${XICOLAB_SERVICE_USER}:${XICOLAB_SERVICE_GROUP:-${XICOLAB_SERVICE_USER}}" "${LOG_FILE}" 2>/dev/null || true
              if command -v setsid >/dev/null 2>&1; then
                setsid runuser -u "${XICOLAB_SERVICE_USER}" -- "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
              else
                nohup runuser -u "${XICOLAB_SERVICE_USER}" -- "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
              fi
            elif [[ "$(id -u)" -eq 0 && -n "${XICOLAB_SERVICE_USER:-}" && "${XICOLAB_SERVICE_USER}" != "root" ]] && command -v su >/dev/null 2>&1; then
              touch "${LOG_FILE}"
              chown "${XICOLAB_SERVICE_USER}:${XICOLAB_SERVICE_GROUP:-${XICOLAB_SERVICE_USER}}" "${LOG_FILE}" 2>/dev/null || true
              if command -v setsid >/dev/null 2>&1; then
                setsid su -s /bin/sh "${XICOLAB_SERVICE_USER}" -c 'exec "$1" "$2"' -- _ "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
              else
                nohup su -s /bin/sh "${XICOLAB_SERVICE_USER}" -c 'exec "$1" "$2"' -- _ "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
              fi
            elif command -v setsid >/dev/null 2>&1; then
              setsid "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
            else
              nohup "${RUNNER}" "${ENV_FILE}" >> "${LOG_FILE}" 2>&1 < /dev/null &
            fi
            echo $! > "${PID_FILE}"
          )
          if [[ "$(id -u)" -eq 0 && -n "${XICOLAB_SERVICE_USER:-}" && "${XICOLAB_SERVICE_USER}" != "root" ]]; then
            chown "${XICOLAB_SERVICE_USER}:${XICOLAB_SERVICE_GROUP:-${XICOLAB_SERVICE_USER}}" "${PID_FILE}" "${LOG_FILE}" 2>/dev/null || true
          fi
          echo "Started (PID $(cat "${PID_FILE}"))."
        fi
        ;;
    esac
    ;;
  stop)
    case "${XICOLAB_SERVICE_MODE}" in
      systemd-system) run_root systemctl stop xicolab.service ;;
      systemd-user)   systemctl --user stop xicolab.service ;;
      *)
        if [[ -f "${PID_FILE}" ]]; then
          pid="$(cat "${PID_FILE}" 2>/dev/null || true)"
          if [[ -n "${pid}" ]] && kill -0 "${pid}" 2>/dev/null; then
            kill "${pid}" 2>/dev/null || true
            for _ in $(seq 1 50); do
              kill -0 "${pid}" 2>/dev/null || break
              sleep 0.1
            done
          fi
          rm -f "${PID_FILE}"
        fi
        echo "Stopped."
        ;;
    esac
    ;;
  restart)
    "$0" stop || true
    sleep 1
    "$0" start
    ;;
  status)
    case "${XICOLAB_SERVICE_MODE}" in
      systemd-system) systemctl status xicolab.service --no-pager ;;
      systemd-user)   systemctl --user status xicolab.service --no-pager ;;
      *)
        if [[ -f "${PID_FILE}" ]] && kill -0 "$(cat "${PID_FILE}")" 2>/dev/null; then
          echo "XIcolab running (PID $(cat "${PID_FILE}")) on http://${XICOLAB_HOST}:${XICOLAB_PORT}/"
        else
          echo "XIcolab is not running."
          exit 1
        fi
        ;;
    esac
    ;;
  logs)
    case "${XICOLAB_SERVICE_MODE}" in
      systemd-system) journalctl -u xicolab.service -n 100 -f ;;
      systemd-user)   journalctl --user -u xicolab.service -n 100 -f ;;
      *)              tail -n 100 -f "${LOG_FILE}" ;;
    esac
    ;;
  url|urls)
    echo "Bind URL: http://${XICOLAB_HOST}:${XICOLAB_PORT}/"
    if [[ -n "${XICOLAB_PUBLIC_ORIGIN:-}" ]]; then
      echo "Public:   ${XICOLAB_PUBLIC_ORIGIN}/"
    fi
    ;;
  token)
    if [[ -n "${XICOLAB_UV_PYTHON_DIR:-}" ]]; then
      export UV_PYTHON_INSTALL_DIR="${XICOLAB_UV_PYTHON_DIR}"
    fi
    if [[ -x "${XICOLAB_INSTALL_DIR}/.venv/bin/python" ]]; then
      "${XICOLAB_INSTALL_DIR}/.venv/bin/python" -c 'import json, sys
with open(sys.argv[1], encoding="utf-8") as f:
    print(json.load(f)["token"])' "${PAIR_FILE}"
    else
      UV_NO_CACHE=1 "${XICOLAB_UV_BIN}" run --locked --no-sync --project "${XICOLAB_INSTALL_DIR}" python -c 'import json, sys
with open(sys.argv[1], encoding="utf-8") as f:
    print(json.load(f)["token"])' "${PAIR_FILE}"
    fi
    ;;
  uninstall)
    "$0" stop || true
    if [[ "${XICOLAB_SERVICE_MODE}" == "systemd-system" ]]; then
      run_root systemctl disable xicolab.service || true
      run_root rm -f /etc/systemd/system/xicolab.service
      run_root systemctl daemon-reload || true
    elif [[ "${XICOLAB_SERVICE_MODE}" == "systemd-user" ]]; then
      systemctl --user disable xicolab.service || true
      rm -f "${HOME}/.config/systemd/user/xicolab.service"
      systemctl --user daemon-reload || true
    fi
    echo "Service removed. State files preserved at: ${XICOLAB_STATE_DIR}"
    ;;
  *)
    echo "Usage: xicolab-ctl {start|stop|restart|status|logs|urls|token|uninstall}"
    exit 1
    ;;
esac
EOF
  } > "${CTL_PATH}"
  chmod 755 "${CTL_PATH}"

  # 5. Wait for /v1/ping readiness (pass token via stdin config, never CLI argv; bypass proxy for local probe)
  info "Waiting for XIcolab controller to respond on http://${HOST}:${PORT}/v1/ping ..."
  local ready=0
  for _ in $(seq 1 20); do
    if require_cmd curl && printf 'header = "Authorization: Bearer %s"\n' "${PAIR_TOKEN}" | curl -fsS --noproxy '*' --max-time 2 -K - "http://${HOST}:${PORT}/v1/ping" >/dev/null 2>&1; then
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
  printf "  Service User : %s\n" "${service_user}"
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
  if [[ "${HAS_DRIVE_OAUTH}" == "0" ]]; then
    if is_root; then
      printf "  %sNext step:%s Place Google Drive OAuth JSON at %s, run: chown root:%s %s && chmod 640 %s && %s restart\n" "${C_GOLD}" "${C_RESET}" "${saved_oauth}" "${service_group}" "${saved_oauth}" "${saved_oauth}" "${CTL_PATH}"
    else
      printf "  %sNext step:%s Place Google Drive OAuth JSON at %s and run: %s restart\n" "${C_GOLD}" "${C_RESET}" "${saved_oauth}" "${CTL_PATH}"
    fi
  fi
  printf "  Manage CLI   : %s {start|stop|restart|status|logs|urls|token|uninstall}\n" "${CTL_PATH}"
  printf "%s============================================================%s\n\n" "${C_GREEN}" "${C_RESET}"
}

main "$@"
