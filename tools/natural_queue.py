"""Bounded queue for genuine ordinary Minecraft worlds (local Kaixin + Qwen).

Run from the project checkout: python -X utf8 -B -u tools/natural_queue.py
No fixture/seed override is accepted. STOP drains existing children without killing
them. Existing separately launched natural worlds must finish before this queue starts.
"""
from __future__ import annotations

import argparse
import http.client
import json
import msvcrt
import os
import secrets
import shutil
import subprocess
import sys
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path

import psutil

ROOT = Path(__file__).resolve().parents[1]
STATE = ROOT / "Kaixin" / "natural-queue"
STOP = STATE / "STOP"
OLD_STOP = ROOT / "Kaixin" / "night" / "STOP"
COMMAND = [
    sys.executable, "-X", "utf8", "-B", "-u",
    "tools/model_lab.py", "--kaixin", "--trained", "--qwen",
    "--training-probe", "--scene", "6", "--empty-start", "--stone-start",
    "--natural",
]
GIB = 1024 ** 3
MAX_WORKERS = 10
MIN_FREE_RAM_GIB = 8
WORLD_PEAK_RAM_GIB = 2.9
MIN_FREE_DISK_GIB = 20
MAX_CPU = 90
MAX_GPU = 95
MAX_VRAM = 82
MIN_FREE_VRAM_MIB = 2048
WORLD_VRAM_HEADROOM_MIB = 768
QWEN_RESERVE_MIB = 6144
LAUNCH_GAP = 20
CLIENT_SETTLE_SECONDS = 15
STALL_SECONDS = 900
FAIL_LIMIT = 3


def iso():
    return datetime.now(timezone.utc).isoformat()


def atomic_json(path, payload):
    tmp = path.with_name(path.name + "." + uuid.uuid4().hex + ".tmp")
    try:
        with tmp.open("x", encoding="utf-8") as f:
            json.dump(payload, f, ensure_ascii=False, indent=2)
            f.write("\n")
            f.flush()
            os.fsync(f.fileno())
        for attempt in range(5):
            try:
                os.replace(tmp, path)
                break
            except PermissionError:
                if attempt == 4:
                    raise
                time.sleep(0.2)
    finally:
        if tmp.exists():
            tmp.unlink()


def same_project_path(path):
    try:
        return Path(path).resolve().is_relative_to(ROOT)
    except (OSError, ValueError):
        return False


def scan_processes(owned):
    """Only inspect commands, never terminate another process."""
    natural, synthetic, external_review, unknown = [], [], [], []
    owned_pids = set(owned)
    for pid in tuple(owned_pids):
        try:
            owned_pids.update(p.pid for p in psutil.Process(pid).children(recursive=True))
        except (psutil.NoSuchProcess, psutil.ZombieProcess):
            pass
        except psutil.AccessDenied:
            unknown.append(pid)

    for p in psutil.process_iter(["pid", "name"]):
        try:
            name = (p.info["name"] or "").lower()
            if not name.startswith(("python", "java")):
                continue
            argv = p.cmdline()
            if not argv:
                continue
            pid = p.pid
            needles = {Path(a).name.lower() for a in argv[1:]}
            if name.startswith("python"):
                if "model_lab.py" in needles and "--natural" in argv:
                    scripts = [a for a in argv if Path(a).name.lower() == "model_lab.py"]
                    path = Path(scripts[0])
                    if not path.is_absolute():
                        path = Path(p.cwd()) / path
                    if same_project_path(path) and pid not in owned_pids:
                        natural.append(pid)
                if "natural_report.py" in needles and "--review-only" in argv:
                    scripts = [a for a in argv if Path(a).name.lower() == "natural_report.py"]
                    path = Path(scripts[0])
                    if not path.is_absolute():
                        path = Path(p.cwd()) / path
                    if same_project_path(path) and pid not in owned_pids:
                        external_review.append(pid)
                if "night.py" in needles:
                    scripts = [a for a in argv if Path(a).name.lower() == "night.py"]
                    path = Path(scripts[0])
                    if not path.is_absolute():
                        path = Path(p.cwd()) / path
                    if same_project_path(path):
                        synthetic.append(pid)
            elif any(a.startswith("-Dpilot.naturalSeed=") for a in argv):
                if "--gameDir" in argv:
                    i = argv.index("--gameDir")
                    if i + 1 < len(argv) and same_project_path(argv[i+1]) and pid not in owned_pids:
                        natural.append(pid)
        except (psutil.NoSuchProcess, psutil.ZombieProcess):
            continue
        except psutil.AccessDenied:
            # Could not establish that a Java/Python process is unrelated.
            unknown.append(p.pid)
    return dict(external_natural_pids=sorted(set(natural)),
                synthetic_pids=sorted(set(synthetic)),
                external_review_pids=sorted(set(external_review)),
                uninspectable_pids=sorted(set(unknown)))


def resources():
    result = {
        "cpu_percent": psutil.cpu_percent(interval=0.3),
        "free_ram_gib": round(psutil.virtual_memory().available / GIB, 2),
        "free_disk_gib": round(shutil.disk_usage(ROOT).free / GIB, 2),
    }
    try:
        raw = subprocess.check_output(
            ["nvidia-smi", "--query-gpu=utilization.gpu,memory.used,memory.total",
             "--format=csv,noheader,nounits"],
            text=True, timeout=6, stderr=subprocess.DEVNULL,
            creationflags=subprocess.CREATE_NO_WINDOW,
        )
        gpu = [tuple(float(x.strip()) for x in row.split(",")) for row in raw.splitlines() if row.strip()]
        if not gpu or any(total <= 0 for _, _, total in gpu):
            raise ValueError("No GPU metrics")
        result["gpu_percent"] = max(util for util, _, _ in gpu)
        result["vram_percent"] = round(max(100*used/total for _, used, total in gpu), 2)
        result["free_vram_mib"] = round(min(total-used for _, used, total in gpu), 1)
    except (OSError, subprocess.SubprocessError, ValueError) as err:
        result["gpu_error"] = type(err).__name__
    return result


def qwen_resident():
    """Read only the localhost Ollama resident model list; no inference or loading."""
    c = http.client.HTTPConnection("127.0.0.1", 11434, timeout=3)
    try:
        c.request("GET", "/api/ps")
        resp = c.getresponse()
        if resp.status != 200:
            return False
        models = json.loads(resp.read()).get("models", [])
        return any((m.get("name") == "qwen3:8b" or m.get("model") == "qwen3:8b")
                   and int(m.get("size_vram", 0)) >= 4*GIB for m in models)
    except (OSError, ValueError, TypeError, http.client.HTTPException):
        return False
    finally:
        c.close()


def readiness(owned, *, defer=False, review=False):
    procs = scan_processes(owned)
    r = resources()
    reasons = []
    if not OLD_STOP.is_file():
        reasons.append("Synthetic queue STOP marker missing: stop old queue before handoff")
    if procs["synthetic_pids"]:
        reasons.append("Synthetic supervisor/worker still present")
    if procs["external_natural_pids"]:
        reasons.append("External natural workers still present: wait for manual workers to finish")
    if procs["external_review_pids"]:
        reasons.append("External natural reviewer still running")
    if procs["uninspectable_pids"]:
        reasons.append("Cannot identify some Python/Java processes safely")
    if r["free_ram_gib"] < MIN_FREE_RAM_GIB:
        reasons.append("Available RAM below 8 GiB")
    if r["free_disk_gib"] < MIN_FREE_DISK_GIB:
        reasons.append("Disk free space below 20 GiB")
    if r["cpu_percent"] >= MAX_CPU:
        reasons.append("CPU busy")
    if "gpu_error" in r:
        reasons.append("GPU telemetry unavailable; no new launches")
    elif r["gpu_percent"] >= MAX_GPU:
        reasons.append("GPU busy")
    elif review:
        r["qwen_resident"] = qwen_resident()
        if r["free_vram_mib"] < QWEN_RESERVE_MIB and not (r["qwen_resident"] and r["free_vram_mib"] >= 512):
            reasons.append("Insufficient free VRAM for serialized local Qwen review")
    elif r["vram_percent"] >= MAX_VRAM or r["free_vram_mib"] < ((MIN_FREE_VRAM_MIB+WORLD_VRAM_HEADROOM_MIB) if defer else QWEN_RESERVE_MIB):
        reasons.append("GPU/VRAM busy; reserve headroom for new world and local verifier")
    return {"resources": r, **procs, "block": reasons}


def evidence(log):
    """Bind stdout record path to this exact run without modifying its raw data."""
    candidate = None
    try:
        with log.open("r", encoding="utf-8", errors="replace") as f:
            for line in f:
                if line.startswith("独立记录目录 "):
                    path = Path(line[len("独立记录目录 "):].strip()).parent.parent.resolve()
                    if (path.parent == (ROOT / ".build").resolve()
                            and path.name.startswith("pilot-sandbox-lab-natural-")):
                        candidate = path
    except OSError:
        pass
    if not candidate:
        return {}
    answer = {"world_directory": str(candidate)}
    for fname, key in (("holdout.json", "holdout"), ("natural-summary.json", "summary")):
        try:
            data = json.loads((candidate / fname).read_text("utf-8"))
            if data.get("world") == "normal-natural":
                answer[key] = data
        except (OSError, ValueError, AttributeError):
            pass
    return answer


def pending_review(world_directory):
    try:
        world = Path(world_directory).resolve()
        if world.parent != (ROOT / ".build").resolve() or not world.name.startswith("pilot-sandbox-lab-natural-"):
            return False
        data = json.loads((world / "natural-summary.json").read_text("utf-8"))
        return (data.get("world") == "normal-natural" and data.get("review_status") == "pending"
                and data.get("review_pending") is True
                and not (world / "natural-review.json").exists() and not (world / "natural-review.claim").exists())
    except (OSError, ValueError, TypeError, AttributeError):
        return False


def valid_world(directory):
    try:
        world = Path(directory).resolve()
        return (world if world.parent == (ROOT / ".build").resolve()
                and world.name.startswith("pilot-sandbox-lab-natural-") else None)
    except (OSError, ValueError, TypeError):
        return None


def read_json(path):
    try:
        return json.loads(Path(path).read_text("utf-8-sig"))
    except (OSError, ValueError, TypeError):
        return None


def append_event(path, payload):
    with path.open("a", encoding="utf-8") as f:
        f.write(json.dumps(payload, ensure_ascii=False) + "\n")
        f.flush()
        os.fsync(f.fileno())


def objective_state(result):
    s = result.get("summary") or {}
    if not s or s.get("goal") == "ordinary_survival":
        return None
    return s.get("objective_met") if type(s.get("objective_met")) is bool else None


def episode_observation(result):
    """Describe actual continuous-episode evidence without treating it as a pass."""
    s = result.get("summary") or {}
    if s.get("goal") != "ordinary_survival":
        return None
    metrics = s.get("progression_metrics") or {}
    return dict(goal="ordinary_survival", episode_seconds=s.get("episode_seconds"),
                ticks=s.get("ticks"), deaths=s.get("deaths"), stop=s.get("stop"),
                record_complete=s.get("record_complete"), time_budget_reached=metrics.get("time_budget_reached"),
                stone_pick_milestone=s.get("stone_pick_milestone"),
                milestones=metrics.get("milestones"), review_scope=s.get("review_scope"),
                review_pending=s.get("review_pending"),
                note="Observed milestones only; not a game success or stone-pick objective label")


def classify(result):
    s = result.get("summary") or {}
    error = s.get("launch_error")
    if error and "timeout" in str(error).lower():
        return "timeout"
    if result.get("return_code") not in (0, None) or error:
        return "launcher_error"
    if not s:
        return "missing_summary"
    if s.get("record_complete") is False:
        return "incomplete_trace"
    if s.get("goal") == "ordinary_survival":
        metrics = s.get("progression_metrics") or {}
        if s.get("record_complete") is not True:
            return "ordinary_episode_incomplete_trace"
        if metrics.get("time_budget_reached") is True:
            return "ordinary_episode_completed"
        # The model's pause is an early end, never a full time-budget completion.
        if s.get("stop") == "模型选择暂停":
            return "ordinary_episode_safe_pause" if s.get("deaths") == 0 else "ordinary_episode_paused"
        return "ordinary_episode_stopped"
    return "objective_met" if s.get("objective_met") is True else "objective_not_met"


def memory_projection(children):
    """Reserve unconsumed peak allocation of live worlds plus the next world."""
    remaining = WORLD_PEAK_RAM_GIB
    entries = []
    for pid,j in children.items():
        rss = 0
        try:
            parent = psutil.Process(pid)
            processes = [parent, *parent.children(recursive=True)]
            for proc in processes:
                try:
                    rss += proc.memory_info().rss
                except (psutil.NoSuchProcess, psutil.ZombieProcess):
                    pass
        except (psutil.NoSuchProcess, psutil.ZombieProcess, psutil.AccessDenied):
            # Unknown use is fully reserved conservatively.
            rss = 0
        current = rss / GIB
        reserve = max(0, WORLD_PEAK_RAM_GIB-current)
        remaining += reserve
        entries.append(dict(pid=pid, current_rss_gib=round(current,2), reserve_gib=round(reserve,2)))
    return dict(next_world_peak_gib=WORLD_PEAK_RAM_GIB, live_worlds=entries,
                projected_free_ram_required_gib=round(MIN_FREE_RAM_GIB+remaining,2))


class Queue:
    def __init__(self, workers, limit, defer, natural_policy, episode_seconds):
        self.natural_policy = natural_policy
        self.episode_seconds = episode_seconds
        # Private-desktop progression timeout = budget + 120s. Reserve another
        # 300s for compilation/startup/reporting before marking a stall. Do not kill.
        self.world_stall_seconds = max(STALL_SECONDS, episode_seconds + 420) if episode_seconds else STALL_SECONDS
        self.workers = self.initial_workers = workers
        self.limit = limit
        self.defer = defer
        self.children = {}
        self.review_batch = int(os.environ.get("KAIXIN_REVIEW_BATCH","0"))
        if not 0<=self.review_batch<=10:raise ValueError("Invalid review batch size")
        self.reviews = []
        self.reviewer = None
        self.started = self.completed = self.consecutive_failures = self.attempted = 0
        self.batch_started = self.reviewed = 0
        self.last_launch = -LAUNCH_GAP
        self.retry_after = 0
        self.block_streak = 0
        self.halt = ""
        self.limits_error = ""
        self.last_guard = None
        self.last_phase = None
        self.session = datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S") + "-" + uuid.uuid4().hex[:8]
        self.session_dir = STATE / "runs" / self.session
        self.session_dir.mkdir(parents=True, exist_ok=False)
        self.reconcile()

    def event(self, kind, run_dir=None, **data):
        # One stable event id is shared across append-only global, session, and run ledgers.
        payload = dict(data)
        payload.update(schema=2, event_id=uuid.uuid4().hex, time=iso(),
                       session=self.session, event=kind)
        append_event(STATE / "ledger.jsonl", payload)
        append_event(self.session_dir / "events.jsonl", payload)
        if run_dir is not None:
            append_event(Path(run_dir) / "events.jsonl", payload)
        print(json.dumps(payload, ensure_ascii=False), flush=True)

    def reconcile(self):
        # The exclusive queue lock is already held and initial handoff established
        # no external natural/review process. Never invent a prior exit time/code.
        for rd in sorted((STATE / "runs").glob("*/*")):
            if not rd.is_dir() or not rd.name[:6].isdigit() or rd.parent == self.session_dir:
                continue
            rp = rd / "result.json"
            manifest = read_json(rd / "run-manifest.json") or {}
            out = rd / "stdout.log"
            if not rp.exists() and (manifest or out.exists()):
                e = evidence(out)
                state = ("recovered_summary" if e.get("summary") else
                         "spawn_unconfirmed" if manifest and not manifest.get("pid") else
                         "interrupted_no_summary")
                recovered = dict(run_id=rd.name, origin_session=rd.parent.name,
                                 recorded_at=iso(), started=manifest.get("started_at"),
                                 seed=manifest.get("seed") if manifest.get("seed") is not None else (e.get("holdout") or {}).get("seed"),
                                 pid=manifest.get("pid"), ended=None, elapsed=None,
                                 return_code=None, state=state, recovered=True,
                                 handling="Preserved prior raw data; original process exit was not observed",
                                 stdout=str(out), **e)
                recovered["objective_met"] = objective_state(recovered)
                if episode_observation(recovered) is not None:
                    recovered["episode_observation"] = episode_observation(recovered)
                atomic_json(rp, recovered)
                self.event("run_reconciled", rd, **recovered)
            result = read_json(rp)
            if not isinstance(result, dict) or not self.defer:
                continue
            world = valid_world(result.get("world_directory"))
            if not world or (rd / "review-result.json").exists():
                continue
            s = read_json(world / "natural-summary.json") or {}
            artifact = read_json(world / "natural-review.json")
            if (world / "natural-review.json").exists() or (world / "natural-review.claim").exists():
                review_result = dict(run_id=rd.name, origin_session=rd.parent.name,
                                      world_directory=str(world), seed=s.get("seed"),
                                      recorded_at=iso(), return_code=None, elapsed=None,
                                      review=artifact, recovered=True,
                                      state=("recovered_review" if artifact else "uncertain_review_claim"),
                                      handling=("Read existing artifact; no repeat request" if artifact else
                                                "Preserved previous claim; no automatic retry"))
                atomic_json(rd / "review-result.json", review_result)
                self.event("review_reconciled", rd, **review_result)
            elif result.get("state") != "identity_mismatch" and pending_review(world):
                self.reviews.append(dict(id=rd.name, directory=str(world), logdir=rd, seed=s.get("seed")))
                self.event("review_recovered_pending", rd, run_id=rd.name, origin_session=rd.parent.name,
                           seed=s.get("seed"), world_directory=str(world), handling="Queued prior real objective data")
            elif s.get("review_mode") == "deferred":
                review_result = dict(run_id=rd.name, world_directory=str(world), seed=s.get("seed"),
                                     recorded_at=iso(), state="review_unavailable", review=None,
                                     reason=s.get("review_status"), handling="No eligible objective start; no request")
                atomic_json(rd / "review-result.json", review_result)
                self.event("review_skip", rd, **review_result)

    def read_limits(self):
        path = STATE / "limits.json"
        before, old_error = self.workers, self.limits_error
        try:
            if not path.exists():
                self.workers = self.initial_workers
            else:
                config = json.loads(path.read_text("utf-8-sig"))
                value = config.get("workers")
                if type(value) is not int or not 1 <= value <= MAX_WORKERS:
                    raise ValueError("workers must be integer 1..10")
                self.workers = value
            self.limits_error = ""
        except (OSError, ValueError, AttributeError) as err:
            self.limits_error = "limits.json invalid; no new worlds: " + str(err)
        if before != self.workers or old_error != self.limits_error:
            self.event("limits_transition", before=before, workers=self.workers,
                       limits_error=self.limits_error, handling="Running worlds left intact")

    def status(self, check, phase):
        data = dict(time=iso(), session=self.session, pid=os.getpid(), phase=phase,
                    limit=self.limit, workers=self.workers, attempted=self.attempted, started=self.started,
                    completed=self.completed, halt=self.halt, command=COMMAND,
                    defer_review=self.defer, batch_started=self.batch_started,
                    natural_policy=self.natural_policy, episode_seconds=self.episode_seconds,
                    world_stall_seconds=self.world_stall_seconds,
                    pending_reviews=len(self.reviews), reviewed=self.reviewed,
                    reviewer_pid=self.reviewer["proc"].pid if self.reviewer else None,
                    limits_error=self.limits_error,
                    retry_wait_seconds=max(0, round(self.retry_after-time.monotonic())),
                    active=[dict(pid=pid, run_id=j["id"], seed=j["seed"], elapsed=round(time.monotonic()-j["start"]))
                            for pid,j in self.children.items()],
                    **check)
        atomic_json(STATE / "status.json", data)

    def launch(self):
        self.attempted += 1
        seed = secrets.randbits(63)
        env = os.environ.copy()
        arms = env.get("KAIXIN_ARM_LIST","").split(",") if env.get("KAIXIN_ARM_LIST") else []
        if arms:
            env["KAIXIN_TRIAL_ARM"]=arms[self.attempted-1]
        arm=env.get("KAIXIN_TRIAL_ARM","base")
        if arm not in ("base","route","field","learned"):raise ValueError("Unknown experiment arm")
        command = [*COMMAND, "--seed", str(seed)]
        rid = f"{self.attempted:06d}-{uuid.uuid4().hex[:8]}"
        rd = self.session_dir / rid
        rd.mkdir()
        log = rd / "stdout.log"
        manifest = dict(schema=2, run_id=rid, session=self.session, seed=seed,
                        requested_at=iso(), command=command, stdout=str(log), trial_arm=arm, trial_batch=env.get("KAIXIN_TRIAL_BATCH"),
                        state="launch_intent", natural_policy=self.natural_policy,
                        episode_seconds=self.episode_seconds, world_stall_seconds=self.world_stall_seconds,
                        review_mode="deferred" if self.defer else "inline")
        atomic_json(rd / "run-manifest.json", manifest)
        self.event("launch_intent", rd, **manifest)
        try:
            with log.open("xb") as f:
                proc = subprocess.Popen(command, cwd=ROOT, env=env, stdin=subprocess.DEVNULL,
                                        stdout=f, stderr=subprocess.STDOUT,
                                        creationflags=subprocess.CREATE_NO_WINDOW)
        except OSError as err:
            result = dict(run_id=rid, seed=seed, command=command, started=None, ended=iso(),
                          return_code=None, objective_met=None, state="spawn_failed",
                          error=str(err), stdout=str(log), handling="Paused queue; raw logs retained")
            atomic_json(rd / "result.json", result)
            self.event("launch_failure", rd, **result)
            raise
        self.started += 1
        self.batch_started += 1
        self.children[proc.pid] = dict(id=rid, seed=seed, dir=rd, log=log, proc=proc,
                                       command=command, start=time.monotonic(), started_at=iso(),
                                       manifest=manifest)
        self.last_launch = time.monotonic()
        self.block_streak = self.retry_after = 0
        try:
            born = psutil.Process(proc.pid).create_time()
        except (psutil.NoSuchProcess, psutil.AccessDenied):
            born = None
        manifest.update(pid=proc.pid, process_create_time=born, started_at=iso(), state="started")
        atomic_json(rd / "run-manifest.json", manifest)
        self.event("launch", rd, run_id=rid, seed=seed, pid=proc.pid,
                   process_create_time=born, batch_started=self.batch_started, command=command)

    def observe(self,j):
        if j.get("world_seen"):
            return
        e = evidence(j["log"])
        world = e.get("world_directory")
        holdout = e.get("holdout")
        if not world or not holdout:
            return
        j["world_seen"] = True
        matches = (holdout.get("seed") == j["seed"] and holdout.get("fixtures") is False
                   and holdout.get("bonus_chest") is False and holdout.get("world") == "normal-natural"
                   and holdout.get("natural_policy") == self.natural_policy
                   and (holdout.get("goal") == "ordinary_survival"
                        and holdout.get("episode_seconds") == self.episode_seconds
                        if self.natural_policy == "progression-v1"
                        else holdout.get("goal") == "stone_pickaxe"))
        j["manifest"].update(world_directory=world, holdout=holdout, seed_verified=matches)
        atomic_json(j["dir"] / "run-manifest.json", j["manifest"])
        self.event("world_identity", j["dir"], run_id=j["id"], seed=j["seed"],
                   world_directory=world, holdout=holdout, seed_verified=matches)
        if not matches:
            self.halt = "World identity/seed mismatch; stop new launches and retain raw output"
            self.event("world_identity_mismatch", j["dir"], run_id=j["id"], seed=j["seed"], handling=self.halt)

    def reap(self):
        for pid,j in list(self.children.items()):
            self.observe(j)
            rc = j["proc"].poll()
            elapsed = round(time.monotonic()-j["start"], 1)
            if rc is None:
                if elapsed > self.world_stall_seconds and not j.get("stalled"):
                    j["stalled"] = True
                    self.halt = f"Probe exceeded {self.world_stall_seconds}s; stop new launches, leave it intact for inspection"
                    self.event("stall", j["dir"], run_id=j["id"], seed=j["seed"], pid=pid,
                               elapsed=elapsed, handling=self.halt)
                continue
            del self.children[pid]
            self.completed += 1
            e = evidence(j["log"])
            result = dict(run_id=j["id"], seed=j["seed"], command=j["command"],
                          started=j["started_at"], ended=iso(), pid=pid, return_code=rc,
                          elapsed=elapsed, stdout=str(j["log"]), **e)
            result["objective_met"] = objective_state(result)
            episode = episode_observation(result)
            if episode is not None:
                result["episode_observation"] = episode
            result["state"] = classify(result)
            result["handling"] = "Raw world and all failure/timeout evidence retained; no automatic retry of seed"
            if (j["manifest"].get("seed_verified") is False
                    or (e.get("holdout") and e["holdout"].get("seed") != j["seed"])):
                result["state"] = "identity_mismatch"
                result["objective_met"] = None
                self.halt = "World seed mismatch detected at exit"
            atomic_json(j["dir"] / "result.json", result)
            self.event("finish", j["dir"], **result)
            if self.defer:
                if e.get("world_directory") and pending_review(e["world_directory"]) and result["state"] != "identity_mismatch":
                    self.reviews.append(dict(id=j["id"], seed=j["seed"], directory=e["world_directory"], logdir=j["dir"]))
                    self.event("review_queued", j["dir"], run_id=j["id"], seed=j["seed"],
                               world_directory=e["world_directory"], handling="Review after all batch clients exit")
                else:
                    info = dict(run_id=j["id"], seed=j["seed"], world_directory=e.get("world_directory"),
                                state="review_unavailable", reason=(e.get("summary") or {}).get("review_status") or result["state"],
                                review=None, recorded_at=iso(), handling="No eligible pending review; preserve raw evidence")
                    atomic_json(j["dir"] / "review-result.json", info)
                    self.event("review_skip", j["dir"], **info)
            if os.environ.get("KAIXIN_TRIAL_BATCH") and (rc or not e.get("summary") or
                    e["summary"].get("deaths",0) or not e["summary"].get("record_complete") or
                    (e["holdout"].get("progression_sources",{}).get("trial_arm")!=j["manifest"]["trial_arm"])):
                self.halt="Trial safety or integrity check failed. Preserve all evidence."
            if rc or not e.get("summary"):
                self.consecutive_failures += 1
            else:
                self.consecutive_failures = 0
            if self.consecutive_failures >= FAIL_LIMIT:
                self.halt = "Three consecutive launcher errors/absent summaries; inspect logs before restart"
                self.event("failure_backoff", j["dir"], run_id=j["id"], seed=j["seed"], handling=self.halt)

    def launch_review(self):
        while self.reviews and not pending_review(self.reviews[0]["directory"]):
            j = self.reviews.pop(0)
            world = Path(j["directory"])
            artifact = read_json(world / "natural-review.json")
            state = ("already_reviewed" if artifact else
                     "uncertain_claim" if (world / "natural-review.claim").exists() else "review_unavailable")
            info = dict(run_id=j["id"], seed=j["seed"], world_directory=j["directory"], review=artifact,
                        state=state, recorded_at=iso(), handling="Skipped duplicate or ineligible local review request; evidence retained")
            if not (j["logdir"] / "review-result.json").exists():
                atomic_json(j["logdir"] / "review-result.json", info)
            self.event("review_skip", j["logdir"], **info)
        if not self.reviews:
            return
        j = self.reviews[0]
        command = [sys.executable, "-X", "utf8", "-B", "-u", "tools/natural_report.py",
                   "--review-only", j["directory"]]
        logfile = j["logdir"] / ("review-"+uuid.uuid4().hex[:8]+".log")
        self.event("review_intent", j["logdir"], run_id=j["id"], seed=j["seed"],
                   command=command, log=str(logfile), world_directory=j["directory"])
        try:
            with logfile.open("xb") as f:
                proc = subprocess.Popen(command, cwd=ROOT, stdin=subprocess.DEVNULL,
                                        stdout=f, stderr=subprocess.STDOUT,
                                        creationflags=subprocess.CREATE_NO_WINDOW)
        except OSError as err:
            self.event("review_launch_error", j["logdir"], run_id=j["id"], seed=j["seed"],
                       error=str(err), handling="Keep pending raw evidence, pause queue for inspection")
            raise
        self.reviews.pop(0)
        self.reviewer = dict(**j, proc=proc, start=time.monotonic(), started_at=iso(), log=str(logfile))
        self.event("review_launch", j["logdir"], run_id=j["id"], seed=j["seed"],
                   pid=proc.pid, world_directory=j["directory"], log=str(logfile))

    def reap_review(self):
        if not self.reviewer:
            return
        j = self.reviewer
        elapsed = round(time.monotonic()-j["start"],1)
        rc = j["proc"].poll()
        if rc is None:
            if elapsed > STALL_SECONDS and not j.get("stalled"):
                j["stalled"] = True
                self.halt = "Reviewer exceeded 900s; leave it intact for inspection"
                self.event("review_stall", j["logdir"], run_id=j["id"], seed=j["seed"],
                           pid=j["proc"].pid, handling=self.halt)
            return
        artifact = read_json(Path(j["directory"]) / "natural-review.json")
        result = dict(run_id=j["id"], seed=j["seed"], world_directory=j["directory"],
                      return_code=rc, started=j["started_at"], ended=iso(), elapsed=elapsed,
                      log=j["log"], review=artifact,
                      state=artifact.get("status") if isinstance(artifact,dict) else "review_missing_artifact",
                      handling="Separate review artifact; never alter original objective summary or retry uncertain request")
        atomic_json(j["logdir"] / "review-result.json", result)
        self.event("review_finish", j["logdir"], **result)
        self.reviewer = None
        self.reviewed += 1

    def settling(self):
        if not self.children:
            return False
        j = max(self.children.values(), key=lambda x:x["start"])
        try:
            world = evidence(j["log"]).get("world_directory")
            return not world or time.time() - (Path(world)/"desktop.json").stat().st_mtime < CLIENT_SETTLE_SECONDS
        except OSError:
            return True

    def owned(self):
        pids = dict(self.children)
        if self.reviewer:
            pids[self.reviewer["proc"].pid] = self.reviewer
        return pids

    def transition(self, check, phase):
        guard=tuple(check["block"])
        if guard != self.last_guard:
            if guard:
                self.event("admission_blocked", reasons=list(guard), resources=check["resources"],
                           admission=check.get("admission"), retry_wait_seconds=max(0,round(self.retry_after-time.monotonic())),
                           handling="Wait/backoff; existing worlds continue")
            elif self.last_guard:
                self.event("admission_recovered", previous_reasons=list(self.last_guard), resources=check["resources"],
                           handling="Recheck before next launch")
            self.last_guard=guard
        if phase != self.last_phase:
            self.event("phase_transition", previous=self.last_phase, phase=phase, active=len(self.children),
                       pending_reviews=len(self.reviews), reviewer_pid=self.reviewer["proc"].pid if self.reviewer else None,
                       reason=self.halt, handling="Drain preserves all ongoing evidence" if phase=="draining" else None)
            self.last_phase=phase

    def run(self):
        self.event("queue_start", pid=os.getpid(), workers=self.workers, limit=self.limit, defer=self.defer,
                   command=COMMAND, natural_policy=self.natural_policy, episode_seconds=self.episode_seconds,
                   world_stall_seconds=self.world_stall_seconds,
                   review_batch=self.review_batch or self.workers,seed_source="secrets.randbits(63) independently per launch")
        while True:
            self.reap()
            self.reap_review()
            self.read_limits()
            cutoff=os.environ.get("KAIXIN_BATCH_END_EPOCH")
            if cutoff and not self.halt:
                remaining=float(cutoff)-time.time()
                if remaining<120 and not self.reviewer and not self.children:
                    self.halt="Time budget exhausted; preserve pending reviews"
                elif remaining<(self.episode_seconds or 360)+240+90*(self.review_batch or self.workers):
                    self.limit=self.started
                    if not self.started:self.halt="No time left for another isolated world"
            if STOP.exists() and not self.halt:
                self.halt = "Natural STOP marker: draining active worlds/reviewer"
                self.event("stop_observed", reason=self.halt, handling="No new launches or reviews; retain pending evidence")
            limit_reached = bool(self.limit and self.started >= self.limit)
            if (self.halt and not self.owned()) or (limit_reached and not self.owned() and not self.reviews):
                self.halt = self.halt or "Requested world count reached and batch reviews completed"
                check = readiness({}, defer=self.defer)
                self.transition(check,"stopped")
                self.status(check, "stopped")
                self.event("queue_stop", reason=self.halt, completed=self.completed, pending_reviews=len(self.reviews))
                return
            review_phase = self.defer and (self.reviewer is not None or (not self.children and bool(self.reviews)))
            check = readiness(self.owned(), defer=self.defer, review=review_phase)
            if not self.halt and not self.reviewer and review_phase and not check["block"] and not STOP.exists():
                try:
                    self.launch_review()
                except OSError as err:
                    self.halt = "Review launcher error; pending raw evidence retained"
                    self.event("review_launch_error", error=str(err), handling=self.halt)
            if self.defer and not self.children and not self.reviews and not self.reviewer:
                self.batch_started = 0
            if not review_phase and not self.halt and not limit_reached:
                check["admission"] = memory_projection(self.children)
                if check["resources"]["free_ram_gib"] < check["admission"]["projected_free_ram_required_gib"]:
                    check["block"].append("Projected live JVM/native peak and next world would breach 8 GiB RAM reserve")
                if self.limits_error:
                    check["block"].append(self.limits_error)
                if self.defer and self.batch_started >= (self.review_batch or self.workers):
                    check["block"].append("Review batch full; drain before serial review")
                if len(self.children) >= self.workers:
                    check["block"].append("Maximum configured active worlds reached")
                if self.settling() or time.monotonic()-self.last_launch < LAUNCH_GAP:
                    check["block"].append("Staggering launches until latest client stabilizes")
                now = time.monotonic()
                if now >= self.retry_after:
                    if check["block"]:
                        self.block_streak += 1
                        self.retry_after = now + min(30, 5*2**min(self.block_streak-1,3))
                    elif not STOP.exists():
                        try:
                            self.launch()
                        except OSError as err:
                            self.halt = "Launcher error: inspect queue log"
                            self.event("launch_error", error=str(err), handling=self.halt)
            phase = ("draining" if self.halt or limit_reached else
                     "reviewing" if review_phase else
                     "running" if self.children else "waiting")
            self.transition(check,phase)
            self.status(check, phase)
            try:
                time.sleep(5)
            except KeyboardInterrupt:
                self.halt = self.halt or "Ctrl+C: draining active worlds/reviewer"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workers", type=int, choices=range(1, MAX_WORKERS+1), default=3)
    parser.add_argument("--worlds", "--max-runs", type=int, default=0, help="0 = run until natural STOP; >0 = limit total launches")
    parser.add_argument("--natural-policy", choices=("baseline","explore-v1","progression-v1"), default="baseline")
    parser.add_argument("--natural-seconds", type=int,
                        help="Progression-v1 episode budget (300..1800s, default 900)")
    parser.add_argument("--defer-review", action="store_true", help="Run a batch of real worlds, then review serially when all clients have exited")
    parser.add_argument("--check", action="store_true", help="Read-only resource/process check; never start clients")
    args = parser.parse_args()
    if args.natural_seconds is not None and args.natural_policy != "progression-v1":
        parser.error("--natural-seconds requires progression-v1")
    episode_seconds = None
    if args.natural_policy != "baseline":
        COMMAND.extend(["--natural-policy", args.natural_policy])
    if args.natural_policy == "progression-v1":
        episode_seconds = args.natural_seconds if args.natural_seconds is not None else 900
        if not 300 <= episode_seconds <= 1800:
            parser.error("Progression episode budget must be 300..1800 seconds")
        COMMAND.extend(["--natural-seconds", str(episode_seconds)])
    if args.defer_review:
        COMMAND.append("--defer-review")
    if args.worlds < 0:
        parser.error("--worlds must be >=0")
    if args.check:
        print(json.dumps({"command": COMMAND, "queue_stop": str(STOP), "stop_exists": STOP.exists(),
                          "natural_policy": args.natural_policy, "episode_seconds": episode_seconds,
                          "world_stall_seconds": max(STALL_SECONDS, episode_seconds+420) if episode_seconds else STALL_SECONDS,
                          **readiness({}, defer=args.defer_review), "admission": memory_projection({})}, ensure_ascii=False, indent=2))
        return 0
    if os.name != "nt":
        raise SystemExit("This isolated-client queue is for Windows")
    STATE.mkdir(parents=True, exist_ok=True)
    lock = STATE / "queue.lock"
    # Lock byte stays held until this queue exits. A stale file is harmless.
    with lock.open("a+b") as handle:
        handle.seek(0, os.SEEK_END)
        if not handle.tell():
            handle.write(b"Q")
            handle.flush()
        handle.seek(0)
        try:
            msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, 1)
        except OSError:
            raise SystemExit("Another natural queue has the lock")
        try:
            if STOP.exists():
                raise SystemExit("Natural STOP exists. Resolve the stop before starting.")
            check = readiness({}, defer=args.defer_review)
            # For initial handoff, don't leave a queue poised to start unexpectedly
            # while other native agents still have active probes or the old queue runs.
            if (check["external_natural_pids"] or check["external_review_pids"] or check["synthetic_pids"]
                    or check["uninspectable_pids"] or not OLD_STOP.is_file()):
                print(json.dumps(check, ensure_ascii=False, indent=2))
                raise SystemExit("Handoff not complete; finish existing workers before starting this queue")
            Queue(args.workers, args.worlds, args.defer_review, args.natural_policy, episode_seconds).run()
            return 0
        finally:
            handle.seek(0)
            msvcrt.locking(handle.fileno(), msvcrt.LK_UNLCK, 1)


if __name__ == "__main__":
    raise SystemExit(main())
