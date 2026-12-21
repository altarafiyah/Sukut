#!/bin/bash
# Usage: bash isolated-performance.sh /path/to/staged/usr
# Private bus, sound server, settings and virtual outputs. No services to leave behind.
set -eu
prefix=$(realpath "${1:?staged usr directory}")
cd "$(dirname "$0")"
export HOME=$(mktemp -d)
export XDG_RUNTIME_DIR="$HOME/run" XDG_STATE_HOME="$HOME/state" XDG_CONFIG_HOME="$HOME/config" XDG_CACHE_HOME="$HOME/cache"
mkdir -m 700 "$XDG_RUNTIME_DIR"
export PULSE_SERVER=unix:$XDG_RUNTIME_DIR/pulse/native PIPEWIRE_RUNTIME_DIR="$XDG_RUNTIME_DIR" PIPEWIRE_REMOTE=pipewire-0
export TEST_PREFIX="$prefix"
dbus-run-session -- bash -eu <<'SH'
pids=()
cleanup() { for pid in "${pids[@]}";do kill "$pid" 2>/dev/null || :;done;wait || :; }
trap cleanup EXIT
pipewire >"$HOME/pipewire.log" 2>&1 & pids+=($!)
sleep .6
wireplumber >"$HOME/wp.log" 2>&1 & pids+=($!)
pipewire-pulse >"$HOME/pulse.log" 2>&1 & pids+=($!)
sleep 1
echo "Test data $HOME"
pactl load-module module-null-sink sink_name=sukut_test sink_properties=device.description=VirtualHeadphones
pactl set-default-sink sukut_test
pactl set-sink-volume sukut_test 50%
"$TEST_PREFIX/libexec/sukut/sukut-host" --tray --window-command /bin/true --engine "$TEST_PREFIX/share/sukut/engine" --icon-theme-path "$TEST_PREFIX/share/icons" >"$HOME/host.log" 2>&1 & pids+=($!)
python3 - <<'PY'
import os,socket,json,subprocess,pathlib,time
path=pathlib.Path(os.environ['XDG_RUNTIME_DIR'])/'sukut/host.socket'
for _ in range(100):
    if path.exists():break
    time.sleep(.1)
def call(*args):
    with socket.socket(socket.AF_UNIX,socket.SOCK_SEQPACKET) as s:
        s.settimeout(15)
        s.connect(str(path))
        s.sendall('\x1f'.join(map(str,args)).encode())
        data=s.recv(1048576).decode()
        assert data.startswith('1'),data
        return data[1:]
def state(**checks):
    for _ in range(150):
        d=json.loads(call('read'))
        if not d['busy'] and all(d.get(k)==v for k,v in checks.items()):return d
        time.sleep(.1)
    raise AssertionError((checks,d))
def pactl(*args):return subprocess.check_output(['pactl',*args],text=True).strip()
before=pactl('get-sink-volume','sukut_test')
assert '50%' in before,before
try:
    state(mode=0,buffering=3)
    call('select',1,'sukut_test',0,3,0)
    print('Smart',state(mode=1,activeBuffering=3)['status'])
    call('performance',4,1,4)
    state(mode=1,activeBuffering=4,cpuSaving=1)
    import array,math,tempfile
    tone=array.array('h',[int(5400*math.sin(i*.041)) for i in range(48000*2) for channel in range(2)])
    def measure(muted):
        gain=-21 if muted else 0
        call('select',2,'sukut_test',0,4,0,1,gain,gain,gain)
        state(mode=2,activeBuffering=4)
        time.sleep(.5)
        args=['--raw','--rate=48000','--channels=2','--format=s16le','--latency-msec=40']
        with tempfile.TemporaryFile() as f:
            rec=subprocess.Popen(['parec','--device=sukut_test.monitor',*args],stdout=f)
            try:
                time.sleep(.25)
                subprocess.run(['pacat','--playback',*args],input=tone.tobytes(),check=True,timeout=8)
                time.sleep(.6)
            finally:
                rec.terminate()
                rec.wait(timeout=3)
            f.seek(0)
            samples=array.array('h',f.read())
            assert len(samples)>96000,len(samples)
            peak=max(map(abs,samples))
            print('Processed monitor',len(samples)//2,'frames, peak',peak,'muted',muted,flush=True)
            return peak
    assert measure(False)>50
    assert measure(True)==0
    call('amp',20)
    state(mode=2,amplificationDb=20)
    for mode in [3,1,2]:
        call('select',mode,'sukut_test',0,4,0,1,-21,-21,-21)
        print('Mode',mode,state(mode=mode,activeBuffering=4)['status'])
    call('select',0)
    state(mode=0)
    time.sleep(.6)
    assert pactl('get-sink-volume','sukut_test')==before
    assert pactl('get-default-sink')=='sukut_test'
    print('PASS Smart → manual High and Light, +20 dB, three modes, Off, default sink and 50% restored')
finally:
    if path.exists():call('exit')
PY
SH
