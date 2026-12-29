""" independently confirm MP4 container/codecs for clips remaining after the UI test. """
import json,pathlib,subprocess
root=pathlib.Path(__file__).parent
for run in (root/'run-no-voice',root/'run-voice'):
    clips=list((run/'videos').glob('*.mp4'))+list((run/'video-circles').glob('*.mp4'))
    assert clips,run
    for p in clips:
        data=json.loads(subprocess.check_output(['ffprobe','-v','error','-show_streams','-show_format','-of','json',str(p)]))
        streams=data['streams'];v=[s for s in streams if s['codec_type']=='video'];a=[s for s in streams if s['codec_type']=='audio']
        assert len(v)==1 and v[0]['codec_name']=='h264' and 'mp4' in data['format']['format_name'],p
        assert all(s['codec_name']=='aac' for s in a),p
        assert v[0]['width']>0 and v[0]['height']>0 and float(data['format']['duration'])>.9,p
        print('FFPROBE_PASS',run.name,p.name,v[0]['width'],v[0]['height'],v[0]['avg_frame_rate'],a and a[0]['codec_name'],data['format']['duration'])
