"""Read-only legacy inventory/export. Writes backups only; never imports or edits a database."""
import argparse
import datetime
import hashlib
import json
from pathlib import Path
from urllib.request import urlopen
from urllib.parse import urlparse

parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--snapshot',type=Path,required=True)
parser.add_argument('--live-url',default='http://127.0.0.1:8080')
parser.add_argument('--output',type=Path,required=True)
args=parser.parse_args()
if urlparse(args.live_url).hostname not in ('localhost','127.0.0.1','::1'):
    raise SystemExit('Only the local existing backend is accepted.')
args.output.mkdir(parents=True,exist_ok=False)
report={'createdAt':datetime.datetime.now(datetime.timezone.utc).isoformat(),'readOnly':True,'imported':False,'gaps':[],'files':{},'counts':{}}
def save(name,data):
    raw=data if isinstance(data,bytes) else json.dumps(data,ensure_ascii=False,indent=2).encode('utf-8')
    (args.output/name).write_bytes(raw)
    report['files'][name]={'sha256':hashlib.sha256(raw).hexdigest(),'bytes':len(raw)}
def get(path):
    with urlopen(args.live_url.rstrip('/')+path,timeout=5) as response:
        return json.load(response)
snapshot={}
if args.snapshot.is_file():
    raw=args.snapshot.read_bytes();save('legacy-snapshot.json',raw);snapshot=json.loads(raw)
    report['counts']['legacyOutlineWorkIds']=len(snapshot.get('outlines',{}))
    report['counts']['legacyPlatformWorkIds']=len(snapshot.get('platformSelections',{}))
else: report['gaps'].append('LEGACY_SNAPSHOT_NOT_FOUND')
try:
    works=get('/works');save('works.json',works);report['counts']['liveWorks']=len(works)
    for work in works:
        wid=work['id'];conversations=get(f'/works/{wid}/conversations');save(f'{wid}-conversations.json',conversations)
        save(f'{wid}-requirements.json',get(f'/works/{wid}/requirements'))
        save(f'{wid}-outlines.json',get(f'/works/{wid}/outlines'))
        save(f'{wid}-publication-setup.json',get(f'/works/{wid}/publication-setup'))
        for conversation in conversations:
            cid=conversation['id'];save(f'{wid}-{cid}-messages.json',get(f'/works/{wid}/conversations/{cid}/messages'))
            save(f'{wid}-{cid}-dialogue.json',get(f'/works/{wid}/conversations/{cid}/dialogue'))
        if conversations:save(f'{wid}-platform-history.json',get(f'/works/{wid}/conversations/{conversations[0]["id"]}/publication-selections'))
    known={work['id'] for work in works}
    report['unmatchedOutlineWorkIds']=sorted(set(snapshot.get('outlines',{}))-known)
except Exception as error:
    report['gaps'].append('LIVE_EXPORT_INCOMPLETE:'+type(error).__name__)
report['gaps']+=['LEGACY_OUTLINE_CONVERSATION_AND_REQUIREMENT_PROVENANCE_NOT_RECONSTRUCTABLE',
    'FULL_REQUIREMENT_HISTORY_NOT_AVAILABLE_FROM_LEGACY_CURRENT_STATE',
    'ALL_LEGACY_QUESTION_AND_OPERATION_REGISTRIES_NOT_EXPORTABLE_BY_EXISTING_HTTP_API',
    'MULTI_GET_EXPORT_IS_A_BACKUP_NOT_AN_ATOMIC_CUTOVER_SNAPSHOT']
save('inventory.json',report)
print(json.dumps({'imported':False,'counts':report['counts'],'gapCount':len(report['gaps']),'backupDirectory':str(args.output)},ensure_ascii=False))
