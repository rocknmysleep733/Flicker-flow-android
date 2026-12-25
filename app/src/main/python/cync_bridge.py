"""Android Cync bridge using OpenCync 0.8.0. Credentials remain in memory only."""
import asyncio, json, random, threading, time, math
from aiohttp import ClientSession
from opencync import Auth, Cync, CyncSwitch
from opencync.devices.capabilities import CyncCapability
from opencync.exceptions import TwoFactorRequiredError

_loop = None
_session = _auth = _api = _selected = None
_devices = {}
_pattern_task = _pattern_stop = None
_pattern_config = {"pattern":"candle","brightness":100,"intensity":62,"speed":55,"variation":45}
_original_brightness = 60
_status = {"connected":False,"device":None,"message":"Not connected","command_latency_ms":None}
_latency_samples = []

def _ensure_loop():
    global _loop
    if _loop and _loop.is_running(): return
    ready = threading.Event()
    def runner():
        global _loop
        _loop = asyncio.new_event_loop()
        asyncio.set_event_loop(_loop)
        ready.set()
        _loop.run_forever()
    threading.Thread(target=runner, name="CyncLoop", daemon=True).start()
    if not ready.wait(10): raise RuntimeError("Cync event loop did not start")

def _call(coro, timeout=45):
    _ensure_loop()
    return asyncio.run_coroutine_threadsafe(coro, _loop).result(timeout)

def _j(value): return json.dumps(value, separators=(",",":"))

def _rows():
    result = []
    for d in _devices.values():
        if isinstance(d, CyncSwitch) and d.supports_capability(CyncCapability.DIMMING):
            try: brightness = int(d.brightness)
            except Exception: brightness = 0
            result.append({"id":str(d.unique_id),"name":str(d.name),"type":int(d.device_type_id),
                "brightness":brightness,"is_on":bool(d.is_on),"online":bool(d.is_online)})
    return result

async def _finish_login():
    global _api, _devices, _status
    _api = await Cync.create(_auth)
    _devices = {str(d.unique_id):d for d in _api.get_devices()}
    rows = _rows()
    _status = {"connected":True,"device":None,"message":"Cync account connected","devices":rows}
    return _status

def login(username, password):
    global _session, _auth, _api, _devices, _status
    async def run():
        global _session, _auth, _api, _devices, _status
        if _api:
            try: await _api.shut_down()
            except Exception: pass
            _api = None
        if _session:
            try: await _session.close()
            except Exception: pass
        _session = ClientSession()
        _auth = Auth(_session, username=username.strip(), password=password)
        try: await _auth.login()
        except TwoFactorRequiredError:
            _status = {"connected":False,"two_factor_required":True,
                       "message":"A verification code was emailed by Cync."}
            return _status
        return await _finish_login()
    try: return _j(_call(run()))
    except Exception as exc:
        _status = {"connected":False,"message":str(exc)}
        return _j(_status)

def verify_two_factor(code):
    async def run():
        await _auth.login(code.strip())
        return await _finish_login()
    try: return _j(_call(run()))
    except Exception as exc: return _j({"connected":False,"message":str(exc)})

def select_device(device_id):
    global _selected, _status
    d = _devices.get(str(device_id))
    if not d: return _j({"ok":False,"message":"Cync dimmer not found."})
    if not isinstance(d,CyncSwitch) or not d.supports_capability(CyncCapability.DIMMING):
        return _j({"ok":False,"message":"Device does not report dimming capability."})
    _selected = d
    _status = {"connected":True,"device":str(d.unique_id),"device_name":str(d.name),
               "message":"Connected to "+str(d.name)}
    return _j({"ok":True,**_status})

def get_status(): return _j({**_status,"devices":_rows() if _api else []})

async def _stop_async(restore=True):
    global _pattern_task, _pattern_stop
    task = _pattern_task
    if task and not task.done():
        _pattern_stop.set()
        try: await asyncio.wait_for(task,timeout=5)
        except Exception: task.cancel()
    _pattern_task = _pattern_stop = None

def stop_pattern():
    try:
        _call(_stop_async(True),10)
        return _j({"ok":True,"running":False})
    except Exception as exc: return _j({"ok":False,"message":str(exc)})

def set_brightness(value):
    async def run():
        if not _selected: raise RuntimeError("Connect and select a Cync dimmer first.")
        v=max(1,min(100,int(value)))
        if not _selected.is_on: await _selected.turn_on()
        started=time.monotonic()
        await _selected.set_brightness(v)
        _latency_samples.append((time.monotonic()-started)*1000)
        del _latency_samples[:-10]
        _status["command_latency_ms"]=round(sum(_latency_samples)/len(_latency_samples))
        return {"ok":True,"brightness":v,"command_latency_ms":_status["command_latency_ms"]}
    try: return _j(_call(run()))
    except Exception as exc: return _j({"ok":False,"message":str(exc)})

def _sample(cfg,t):
    intensity=max(0.0,min(1.0,float(cfg.get("intensity",62))/100))
    variation=max(0.0,min(1.0,float(cfg.get("variation",45))/100))
    pattern=cfg.get("pattern","candle")
    swing=58*intensity
    noise=random.uniform(-1,1)*swing*(0.18+variation*0.72)
    if pattern=="candle":
        value=72-swing*0.22+noise+random.uniform(-12,8)*variation
    elif pattern=="fire":
        value=62+15*intensity*(0.5+0.5*math.sin(t*2.4))+noise
    elif pattern in ("storm","storm"):
        value=random.uniform(88,100) if random.random()<(0.025+intensity*0.06) else 18+random.uniform(-5,12)+noise*0.22
    elif pattern=="heartbeat":
        phase=t%2.2
        pulse=88 if phase<0.18 else 36 if phase<0.42 else 78 if phase<0.58 else 30 if phase<0.82 else 18
        value=18+(pulse-18)*intensity+noise*0.12
    else: value=random.uniform(18,100)
    return int(max(3,min(100,value)))

async def _pattern_loop():
    global _original_brightness
    if not _selected: raise RuntimeError("Connect and select a Cync dimmer first.")
    try:
        if not _selected.is_on: await _selected.turn_on()
        try: _original_brightness=int(_selected.brightness)
        except Exception: _original_brightness=60
        started=time.monotonic()
        while not _pattern_stop.is_set():
            cfg=dict(_pattern_config)
            command_started=time.monotonic()
            master=max(1,min(100,int(cfg.get("brightness",100))))
            output=max(1,min(100,round(_sample(cfg,time.monotonic()-started)*master/100)))
            await _selected.set_brightness(output)
            _latency_samples.append((time.monotonic()-command_started)*1000)
            del _latency_samples[:-10]
            _status["command_latency_ms"]=round(sum(_latency_samples)/len(_latency_samples))
            speed=max(0,min(100,int(cfg.get("speed",55))))
            # Three-times faster response curve; Cync network latency still limits real output rate.
            await asyncio.sleep((0.28+(100-speed)*0.006)/3.0)
    finally:
        if _selected:
            try: await _selected.set_brightness(max(1,min(100,int(_original_brightness or 60))))
            except Exception: pass

def start_pattern(config_json):
    global _pattern_task,_pattern_stop
    try:
        _pattern_config.update(json.loads(config_json))
        async def run():
            global _pattern_task,_pattern_stop
            await _stop_async(False)
            _pattern_stop=asyncio.Event()
            _pattern_task=asyncio.create_task(_pattern_loop())
            await asyncio.sleep(0)
            return {"ok":True,"running":True}
        return _j(_call(run()))
    except Exception as exc: return _j({"ok":False,"message":str(exc)})

def update_pattern(config_json):
    try:
        _pattern_config.update(json.loads(config_json))
        return _j({"ok":True})
    except Exception as exc: return _j({"ok":False,"message":str(exc)})

def shutdown():
    async def run():
        global _api,_session
        await _stop_async(True)
        if _api: await _api.shut_down(); _api=None
        if _session: await _session.close(); _session=None
    try: _call(run(),15); return _j({"ok":True})
    except Exception as exc: return _j({"ok":False,"message":str(exc)})