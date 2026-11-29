import csv,pathlib,sys
root=pathlib.Path(__file__).resolve().parent.parent/"backlog"
read=lambda n:list(csv.DictReader(open(root/n,newline="",encoding="utf-8")))
S=read("sprints.csv"); order={r["sprint_id"]:i for i,r in enumerate(S)}; by={r["sprint_id"]:r for r in S}; errs=[]
if len(order)!=len(S): errs.append("duplicate sprint id")
for r in S:
    for d in r["depends_on"].split():
        if d not in order or order[d]>=order[r["sprint_id"]]: errs.append(f'{r["sprint_id"]}: dependency {d} missing or later')
        elif r["status"]=="Done" and by[d]["status"]!="Done": errs.append(f'{r["sprint_id"]}: done before {d}')
used={f for r in S for f in r["features"].split()}
want={r["feature_id"] for r in read("traceability.csv")}
if used!=want or len(want)!=62: errs.append(f"feature coverage: missing {want-used}, unknown {used-want}, total {len(want)}")
print("\n".join(errs) or f"OK: {len(S)} sprints, {len(want)} features"); sys.exit(bool(errs))
