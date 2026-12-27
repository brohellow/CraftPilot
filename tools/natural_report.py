"""Read evidence from one fresh ordinary-world probe; never relabel or modify the raw trace."""
import argparse,datetime,hashlib,http.client,json,os,re,uuid
from pathlib import Path

PROJECT=Path(__file__).resolve().parents[1]

def rows(path,issues=None):
    if not path.is_file():return []
    if issues is None:
        return [json.loads(line) for line in path.read_text("utf8").splitlines() if line.strip()]
    result=[]
    for number,line in enumerate(path.read_bytes().splitlines(),1):
        if not line.strip():continue
        try:
            row=json.loads(line)
            if not isinstance(row,dict):raise ValueError("expected JSON object")
            result.append(row)
        except (ValueError,UnicodeDecodeError) as e:
            # Keep original bytes untouched; partial launch/timeout evidence is not a pass.
            issues.append(dict(file=path.name,line=number,error=type(e).__name__))
    return result

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest() if path.is_file() else None

def source_hashes(work,trace_file):
    return dict(holdout=sha(work/"holdout.json"),trace=sha(trace_file) if trace_file else None,
                decisions=sha(work/"kaixin.jsonl"))

def write_new_json(path,data):
    """Publish a new artifact atomically without replacing a prior result."""
    if path.exists():raise FileExistsError(path)
    tmp=path.with_name(path.name+"."+uuid.uuid4().hex+".tmp")
    with tmp.open("xb") as out:
        out.write(json.dumps(data,ensure_ascii=False,indent=2).encode("utf8"))
        out.flush()
        os.fsync(out.fileno())
    if path.exists():raise FileExistsError(path)
    tmp.replace(path)

def evidence_events(trace,progression=False):
    fields=("tick","type","detail","inventoryDelta","inventory","health","hunger")
    kinds=("start","action","result","interrupted","failure","stop","pickup","felled")
    if progression:
        fields+=("request","actionCode","position","biome","daylight")
        kinds+=("request_cancelled","torch")
    return [{k:r.get(k) for k in fields} for r in trace if r.get("type") in kinds]

VERDICT_SCHEMA = {
    "type": "object", "properties": {
        "verdict": {"type": "string", "enum": ["pass", "fail", "inconclusive"]},
        "reason": {"type": "string", "minLength": 1},
    }, "required": ["verdict", "reason"], "additionalProperties": False,
}

class ReviewParserError(ValueError):
    def __init__(self, code):
        super().__init__(code)
        self.code = code

def _require(ok, code):
    if not ok:
        raise ReviewParserError(code)

def _unique_keys(pairs):
    result = {}
    for k, v in pairs:
        _require(k not in result, "duplicate_json_key")
        result[k] = v
    return result

def _reject_constant(value):
    raise ValueError(value)

def _strict_json(data, code):
    try:
        return json.loads(data, object_pairs_hook=_unique_keys, parse_constant=_reject_constant)
    except ReviewParserError:
        raise
    except (ValueError, TypeError, UnicodeError):
        raise ReviewParserError(code)

def parse_qwen_review(raw, http_status):
    """Validate the exact captured response; never translate evidence into a judge verdict."""
    _require(http_status == 200, "http_error")
    reply = _strict_json(raw, "invalid_envelope_json")
    _require(isinstance(reply, dict), "invalid_envelope_type")
    _require(reply.get("model") == "qwen3:8b", "unexpected_model")
    _require(reply.get("done") is True, "incomplete")
    _require(reply.get("done_reason") != "length", "truncated_output")
    _require(reply.get("done_reason") == "stop", "unknown_completion_reason")
    msg = reply.get("message")
    _require(isinstance(msg, dict), "missing_message")
    _require(msg.get("role") == "assistant", "unexpected_role")
    content = msg.get("content")
    _require(isinstance(content, str) and bool(content.strip()), "empty_content")
    result = _strict_json(content, "invalid_verdict_json")
    _require(isinstance(result, dict), "invalid_verdict_type")
    _require("verdict" in result, "missing_verdict")
    _require("reason" in result, "missing_reason")
    _require(set(result) == {"verdict", "reason"}, "unexpected_verdict_keys")
    _require(result["verdict"] in ("pass", "fail", "inconclusive"), "invalid_verdict_enum")
    _require(isinstance(result["reason"], str) and bool(result["reason"].strip()), "invalid_reason")
    return result

def compare_judge_to_objective(summary, verdict):
    """Describe disagreement without altering the judge or objective evidence."""
    goal = summary.get("goal")
    objective = summary.get("objective_met")
    # A continuous survival run's review is evidence consistency, never game pass/fail.
    if goal != "stone_pickaxe":
        return dict(scope=summary.get("review_scope") or "not_stone_pickaxe", objective_met=None,
                    verdict_objective_conflict=None, comparison_status="not_applicable")
    result = dict(scope="stone_pickaxe_objective_comparison", objective_met=objective,
                  verdict_objective_conflict=None, comparison_status="not_comparable")
    if (type(objective) is not bool or summary.get("record_complete") is not True
            or summary.get("trace_parse_issues") or not verdict):
        return result
    actual = verdict.get("verdict")
    if actual not in ("pass", "fail"):
        return result
    conflict = (actual == "pass") != objective
    result.update(verdict_objective_conflict=conflict, comparison_status="conflict" if conflict else "agreement")
    return result

def review_packet(summary,events):
    milestones=summary.get("progression_metrics",{}).get("milestones",summary.get("checkpoints",{}))
    keyticks=set(milestones.values())
    rows=[]
    for i,e in enumerate(events):
        k=e.get("type")
        if k in ("start","stop","interrupted","request_cancelled","failure","result","torch") or e.get("tick") in keyticks:
            rows.append([i,e.get("tick"),k,str(e.get("detail",""))[:64],e.get("inventoryDelta") or {}])
    core=[r for r in rows if r[2] in ("start","stop","interrupted","request_cancelled") or r[1] in keyticks]
    # Preserve representative failures and verified target gains even when pickup was first.
    seen=set()
    for r in rows:
        if r[2] not in ("failure","result"):continue
        key=(r[2],r[3].split(" · ")[0])
        if key not in seen and len(seen)<18:
            seen.add(key);core.append(r)
    keep={r[0]:r for r in rows[:3]+rows[-6:]+core}
    return dict(goal=summary["goal"],initial=summary.get("initial"),final=summary.get("final"),
                first_seen_game_ticks=[dict(item=k,first_seen_at_tick=t) for k,t in milestones.items()],
                stop=summary.get("stop"),elapsed_game_ticks=summary.get("ticks"),
                failures=summary.get("failure_events"),deaths=summary.get("deaths"),
                event_count=len(events),sample_columns=["index","tick","type","detail","inventoryDelta"],
                sampled_events=[keep[i] for i in sorted(keep)])

def citations(packet):
    refs={}
    for row in packet["sampled_events"]:
        i,t,kind,detail,delta=row
        if kind in ("pickup","action","felled"):continue
        changes=",".join(f"{k}={v:+d}" for k,v in sorted(delta.items()) if isinstance(v,int) and v>0)
        if not changes:changes=detail.split(" · ")[0][:30]
        refs[f"E{i} {kind} {changes}"]=row
    return refs

def request_qwen(summary,events,capture_raw=None):
    # Same independent judge and local-only endpoint as the original inline review.
    guide=("独立核对普通Minecraft连续生存的真实库存、行动/失败事件和里程碑。只判断证据是否支持已报告的具体里程碑和停止原因，pass表示证据一致，不代表通关、完成整夜或自主成功；记录不足判inconclusive。仅返回 JSON {verdict: pass/fail/inconclusive, reason: 简短证据}。"
           if summary.get("goal")=="ordinary_survival" else
           "独立评估Minecraft普通新世界开局。真实空背包开始、自然获得原木、木镐、至少三石料、石镐均有顺序证据才通过。核对库存和实际事件，未达目标判 fail，记录不足判 inconclusive。不要假设模组成功；仅返回 JSON {verdict: pass/fail/inconclusive, reason: 简短证据}。")
    packet=review_packet(summary,events)
    refs=citations(packet)
    if not refs:raise ReviewParserError("no_citable_event")
    schema={**VERDICT_SCHEMA,"properties":{**VERDICT_SCHEMA["properties"],"reason":{"type":"string","enum":list(refs)}}}
    body=dict(model="qwen3:8b",stream=False,think=False,keep_alive="30s",messages=[
         {"role":"system","content":guide+" first_seen_at_tick及tick是时间，绝不是物品数量。数量只能引用inventoryDelta或final。事件是节选，未展示过程判证据不足。reason只能原封不动引用一条与判定最相关的证据，E编号对应事件index。优先引用关键物品增量或直接导致失败的事件。"},
         {"role":"user","content":json.dumps(dict(packet,allowed_citations=list(refs)),ensure_ascii=False,separators=(',',':'))}],
         format=schema,options={"num_predict":256,"temperature":0,"num_ctx":6144})
    c=http.client.HTTPConnection("127.0.0.1",11434,timeout=80)
    try:
        c.request("POST","/api/chat",json.dumps(body),{"Content-Type":"application/json"})
        resp=c.getresponse();raw=resp.read()
        if capture_raw:capture_raw(raw,resp.status)
        verdict=parse_qwen_review(raw,resp.status)
        _require(verdict["reason"] in refs,"unverified_citation")
        return verdict
    finally:c.close()

def summarize(work,seed,defer_review=False,launch_error=None):
    work=Path(work)
    directory=work/"CraftPilotMemory"/"records"
    trace_files=sorted(directory.glob("[0-9]*.jsonl"))
    trace_file=trace_files[-1] if trace_files else None
    issues=[] if defer_review else None
    trace=rows(trace_file,issues) if trace_file else []
    decisions=rows(work/"kaixin.jsonl",issues)
    start=next((r for r in trace if r.get("type")=="start"),{})
    final=trace[-1] if trace else {}
    checks={}
    for row in trace:
        bag=row.get("inventory",{})
        tests={"wood":any(v>0 and k.endswith("_log") for k,v in bag.items()),
               "wooden_pickaxe":bag.get("wooden_pickaxe",0)>0,
               "stone":sum(bag.get(k,0) for k in ("cobblestone","cobbled_deepslate","blackstone"))>=3,
               "stone_pickaxe":bag.get("stone_pickaxe",0)>0}
        for k,matched in tests.items():
            if matched:checks.setdefault(k,row.get("tick"))
    ordered=list(checks.keys())==["wood","wooden_pickaxe","stone","stone_pickaxe"]
    objective_met=bool(start and not start.get("inventory") and ordered and final.get("inventory",{}).get("stone_pickaxe",0)>0 and not issues)
    meta=json.loads((work/"holdout.json").read_text("utf8"))
    events=evidence_events(trace,meta.get("goal")=="ordinary_survival")
    summary=dict(world="normal-natural",seed=seed,natural_policy=meta.get("natural_policy","baseline"),goal="stone_pickaxe",objective_met=objective_met,
                 initial=start.get("inventory"),final=final.get("inventory"),checkpoints=checks,ticks=final.get("tick"),
                 deaths=final.get("deaths"),min_health=min((r["health"] for r in trace if "health" in r),default=None),
                 min_hunger=min((r["hunger"] for r in trace if "hunger" in r),default=None),
                 decisions=len(decisions),failure_events=sum(r.get("type")=="failure" for r in trace),
                 interruption_events=sum(r.get("type")=="interrupted" for r in trace),
                 stop=final.get("detail"),trace=trace_file.name if trace_file else None,
                 policy_sources=sorted({(r.get("source",""),r.get("policy") or "",r.get("policy_sha256") or "") for r in decisions}))
    if meta.get("goal")=="ordinary_survival":
        # No single stone-pick success label for the continuous natural episode.
        from collections import Counter
        import math
        milestones=dict(checks)
        for row in trace:
            bag=row.get("inventory",{});tick=row.get("tick")
            for item in ("stone_axe","stone_sword","furnace","charcoal","torch","raw_iron","iron_ingot","iron_pickaxe"):
                if bag.get(item,0)>0:milestones.setdefault("inventory_"+item,tick)
            if any(v>0 and k in {"apple","bread","carrot","beef","porkchop","mutton","cooked_beef","cooked_porkchop","cooked_mutton","cooked_chicken","cooked_rabbit","cooked_salmon","cooked_cod"} for k,v in bag.items()):
                milestones.setdefault("real_food",tick)
            if row.get("type")=="result" and str(row.get("detail","")).startswith("eat · "):milestones.setdefault("eat_action_result",tick)
            if row.get("type")=="result" and str(row.get("detail","")).startswith("shelter · "):milestones.setdefault("shelter_action_result_not_house_verification",tick)
            if row.get("type")=="torch":milestones.setdefault("actual_torch_event",tick)
        displacement=0.
        previous=None
        for row in trace:
            pos=row.get("position")
            if isinstance(pos,list) and len(pos)==3:
                if previous and previous.get("dimension")==row.get("dimension") and previous.get("deaths")==row.get("deaths"):
                    displacement+=math.dist(previous["position"],pos)
                previous=row
        accepted_requests={r.get("request") for r in trace if r.get("type")=="action" and r.get("actionCode")}
        proposals=[r for r in decisions if not r.get("request_replayed")]
        multi_proposals=[r for r in proposals if r.get("decision_kind") in ("model_rank","bounded_explore") and len(r.get("candidate_actions",[]))>=2]
        summary.update(goal="ordinary_survival",objective_met=None,stone_pick_milestone="stone_pickaxe" in checks,
            review_scope="progression_evidence_not_game_pass",episode_seconds=meta.get("episode_seconds"),
            progression_metrics=dict(milestones=milestones,
                time_budget_reached=final.get("type")=="stop" and final.get("detail")=="自然连续生存：试验时限到达",
                sampled_displacement_lower_bound=round(displacement,2),
                decision_kinds=dict(Counter(r.get("decision_kind","unknown") for r in decisions)),
                proposal_count=len(proposals),multicandidate_proposals=len(multi_proposals),
                actually_started_multicandidate_model_or_random=sum(r.get("state",{}).get("requestId") in accepted_requests for r in multi_proposals),
                evidence_review_sampling="Qwen input uses bounded event sample; full raw events and source hashes remain independent",
                request_cancellations=sum(r.get("type")=="request_cancelled" for r in trace),
                pickup_substep_interruptions=sum(r.get("type")=="pickup" and isinstance(r.get("detail"),dict) and r["detail"].get("outcome")=="中断" for r in trace)))
    target=work/"natural-summary.json"
    if defer_review:
        # Objective summary remains immutable. The independent review will be a separate artifact.
        summary.update(review_mode="deferred",review_status="pending" if start else "unavailable",
            review_pending=bool(start),record_complete=bool(final.get("type")=="stop" and not issues),
            evidence_sha256=source_hashes(work,trace_file),trace_parse_issues=issues)
        if launch_error:summary["launch_error"]=launch_error
        write_new_json(target,summary)
        print("NATURAL EVIDENCE",json.dumps(summary,ensure_ascii=False),flush=True)
        print("NATURAL REVIEW DEFERRED",summary["review_status"],flush=True)
        return summary
    target.write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding="utf8")
    print("NATURAL EVIDENCE",json.dumps(summary,ensure_ascii=False),flush=True)
    if not start:return summary
    try:summary["qwen_review"]=request_qwen(summary,events)
    except (ValueError,KeyError,TypeError,OSError,http.client.HTTPException) as e:
        summary["qwen_error"]=type(e).__name__+": "+str(e)
    target.write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding="utf8")
    print("NATURAL REVIEW",json.dumps(summary.get("qwen_review",summary.get("qwen_error")),ensure_ascii=False),flush=True)
    return summary

def review_only(work,project=PROJECT):
    """Review a completed deferred ordinary-world trace independently; never start Java."""
    work=Path(work).resolve(strict=True)
    expected=(Path(project).resolve()/".build").resolve()
    if work.parent!=expected or not re.fullmatch(r"pilot-sandbox-lab-natural-\d+",work.name) or not work.is_dir():
        raise ValueError("Review must be an exact completed ordinary-world .build directory")
    meta_path=work/"holdout.json";summary_path=work/"natural-summary.json"
    for path in (meta_path,summary_path):
        if path.resolve().parent!=work:raise ValueError("Evidence outside world")
    meta=json.loads(meta_path.read_text("utf8"))
    original=summary_path.read_bytes();summary=json.loads(original)
    summary_hash=hashlib.sha256(original).hexdigest()
    if (meta.get("world")!="normal-natural" or meta.get("fixtures") is not False or meta.get("bonus_chest") is not False
        or meta.get("review_mode")!="deferred" or summary.get("world")!="normal-natural" or meta.get("seed")!=summary.get("seed")):
        raise ValueError("Not a completed deferred ordinary-world probe")
    target=work/"natural-review.json"
    if target.exists():
        previous=json.loads(target.read_text("utf8"))
        if previous.get("summary_sha256")!=summary_hash or previous.get("status") not in ("complete","error"):
            raise ValueError("Existing review differs from immutable objective summary")
        print("NATURAL REVIEW ALREADY RECORDED",json.dumps(previous,ensure_ascii=False),flush=True)
        return previous
    if summary.get("review_status")!="pending" or summary.get("review_pending") is not True:
        raise ValueError("No eligible pending review")
    # An interrupted/uncertain review is not silently sent again. Preserve this exclusive claim.
    claim=work/"natural-review.claim"
    with claim.open("x",encoding="utf8") as out:
        json.dump(dict(pid=os.getpid(),summary_sha256=summary_hash,started=datetime.datetime.now(datetime.timezone.utc).isoformat()),out)
    artifact=dict(schema=1,reviewer_version="natural-schema-3",reviewer_sha256=sha(Path(__file__)),seed=summary.get("seed"),natural_policy=summary.get("natural_policy"),
        summary_file=summary_path.name,summary_sha256=summary_hash,review_pending=False,
        model="qwen3:8b",endpoint="http://127.0.0.1:11434/api/chat",raw_response_file=None,
        reviewed_at=datetime.datetime.now(datetime.timezone.utc).isoformat())
    raw_path=work/"natural-review-raw.http-body"
    def capture(raw,status):
        with raw_path.open("xb") as out:out.write(raw)
        artifact.update(raw_response_file=raw_path.name,raw_response_sha256=hashlib.sha256(raw).hexdigest(),http_status=status)
    try:
        trace_name=summary.get("trace","")
        if not isinstance(trace_name,str) or not re.fullmatch(r"\d+-[0-9a-fA-F-]+\.jsonl",trace_name):
            raise ValueError("Trace filename unavailable")
        trace_dir=work/"CraftPilotMemory"/"records"
        trace=trace_dir/trace_name
        if trace.resolve().parent!=trace_dir.resolve() or not trace.resolve().is_relative_to(work):
            raise ValueError("Trace resolves outside world")
        for path in (work/"kaixin.jsonl",meta_path):
            if not path.resolve().is_relative_to(work):raise ValueError("Evidence outside world")
        if source_hashes(work,trace)!=summary.get("evidence_sha256"):
            raise ValueError("Objective evidence changed after summary")
        issues=[]
        evidence=rows(trace,issues)
        if not any(r.get("type")=="start" for r in evidence):raise ValueError("Missing actual start event")
        events=evidence_events(evidence,summary.get("goal")=="ordinary_survival")
        packet=review_packet(summary,events)
        packet["allowed_citations"]=list(citations(packet))
        write_new_json(work/"natural-review-evidence.json",packet)
        artifact["review_evidence_sha256"]=sha(work/"natural-review-evidence.json")
        verdict=request_qwen(summary,events,capture_raw=capture)
        if summary_path.read_bytes()!=original or source_hashes(work,trace)!=summary.get("evidence_sha256"):
            raise ValueError("Objective evidence changed during review")
        artifact.update(status="complete",qwen_review=verdict,cited_event=citations(packet)[verdict["reason"]],
                        citation_verified=True,scope_note="Citation verified against trace, judgment remains independent and fallible")
        artifact["judge_objective_comparison"]=compare_judge_to_objective(summary,verdict)
    except Exception as err:
        artifact.update(status="error",qwen_error=type(err).__name__+": "+str(err))
        if isinstance(err, ReviewParserError):artifact["qwen_error_code"]=err.code
    artifact["finished_at"]=datetime.datetime.now(datetime.timezone.utc).isoformat()
    write_new_json(target,artifact)
    print("NATURAL REVIEW",json.dumps(artifact,ensure_ascii=False),flush=True)
    return artifact

if __name__=="__main__":
    parser=argparse.ArgumentParser(description="Review an existing completed deferred natural trace; no Minecraft client")
    parser.add_argument("--review-only",required=True,metavar="WORLD_DIRECTORY")
    args=parser.parse_args()
    review_only(args.review_only)
