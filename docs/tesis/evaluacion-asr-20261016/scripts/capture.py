"""Bounded local REF1 UART collector. No audio printed, uploaded, or gap-filled."""
import argparse, binascii, json, pathlib, struct, time, wave
import re
HEADER=struct.Struct('<4sIIIIHHII')
LOG_CAP=160*1024*1024
class Collector:
    def __init__(self, directory):
        self.directory=pathlib.Path(directory)
        if self.directory.exists() and any(self.directory.iterdir()):raise ValueError('Output directory must be empty; preserve previous captures')
        self.directory.mkdir(parents=True, exist_ok=True)
        self.sessions={}; self.bad=0; self.records=0; self.last_seq={};self.control_drops=0;self.capture_error=None
    def feed(self,line):
        if not line.startswith(b'@REF1 '):
            if b'AUDIO_REFERENCE' in line:
                match=re.search(rb'control_drops=(\d+)',line)
                if match:self.control_drops=max(self.control_drops,int(match[1]))
            return
        try:
            if len(line)>1040:raise ValueError('oversize')
            raw=bytes.fromhex(line[6:].strip().decode('ascii'))
            if len(raw)<36:raise ValueError('short')
            magic,boot,session,peer,offset,n,kind,drops,seq=HEADER.unpack(raw[:32])
            if magic!=b'REF1' or n>480 or n%2 or len(raw)!=36+n or kind not in (0,1,2,3):raise ValueError('header')
            if (kind==0 and n==0) or (kind!=0 and n):raise ValueError('length')
            if binascii.crc32(raw[:-4])&0xffffffff!=struct.unpack('<I',raw[-4:])[0]:raise ValueError('crc')
        except (ValueError,UnicodeError,struct.error):self.bad+=1;return
        self.records+=1
        key=f'{boot:08x}-{session}-{peer}'
        state=self.sessions.setdefault(key,dict(boot_id=boot,session=session,peer_epoch=peer,records=[],segments=[],eos=False,stopped=False,drops=0,first_drop_counter=drops))
        state['drops']=drops
        previous=self.last_seq.get(boot)
        if previous is not None and seq!=previous+1:state['records'].append(dict(event='sequence_gap',expected=previous+1,actual=seq))
        self.last_seq[boot]=seq
        if kind==0:
            if state['eos']:state['records'].append(dict(event='data_after_eos',offset=offset))
            payload=raw[32:-4]; segments=state['segments']
            if not segments or offset!=segments[-1]['end']:
                if not segments and offset:state['records'].append(dict(event='missing_head',expected=0,actual=offset))
                if segments:state['records'].append(dict(event='source_gap_or_order',expected=segments[-1]['end'],actual=offset))
                path=self.directory/f'{key}-segment{len(segments):03d}.pcm'
                segments.append(dict(start=offset,end=offset,path=path.name,bytes=0))
            segment=segments[-1]
            with (self.directory/segment['path']).open('ab') as out:out.write(payload)
            segment['end']=offset+n//2;segment['bytes']+=n
            state['records'].append(dict(event='pcm',offset=offset,samples=n//2,seq=seq,crc_ok=True))
        elif kind==1:
            state['eos']=True; state['source_end']=offset
            if state['segments'] and state['segments'][-1]['end']!=offset:state['records'].append(dict(event='missing_tail',actual=state['segments'][-1]['end'],expected=offset))
        elif kind==2:state['stopped']=True;state['cap_offset']=offset
        else:state['records'].append(dict(event='armed',seq=seq))
    def finish(self):
        for state in self.sessions.values():
            uncertain=any(r['event'] in ('source_gap_or_order','sequence_gap','missing_head','missing_tail','data_after_eos') for r in state['records'])
            state['complete']=bool(state['eos'] and not state['stopped'] and not uncertain and self.bad==0 and self.control_drops==0 and not self.capture_error)
            state['drop_counter_delta']=state['drops']-state['first_drop_counter']
            for seg in state['segments']:
                pcm=self.directory/seg['path']
                with wave.open(str(pcm.with_suffix('.wav')),'wb') as w:
                    w.setnchannels(1);w.setsampwidth(2);w.setframerate(8000);w.writeframes(pcm.read_bytes())
        manifest=dict(format='REF1-PCM8k',source_rate=8000,channels=1,sample_format='PCM16LE',bad_records=self.bad,valid_records=self.records,control_drops=self.control_drops,capture_error=self.capture_error,gaps_filled=False,sessions=self.sessions)
        (self.directory/'manifest.json').write_text(json.dumps(manifest,indent=2),encoding='utf8')
        return manifest

def main():
    p=argparse.ArgumentParser();p.add_argument('--port');p.add_argument('--input-log');p.add_argument('--out',required=True);p.add_argument('--seconds',type=float,default=600)
    a=p.parse_args();c=Collector(a.out)
    if a.input_log:
        with open(a.input_log,'rb') as f:
            total=0
            while True:
                line=f.readline(4097)
                if not line:break
                total+=len(line)
                if total>LOG_CAP:c.capture_error='input_log_cap_32MiB';break
                c.feed(line)
    else:
        if not a.port:p.error('--port or --input-log required')
        import serial
        # No DTR/RTS reset; firmware baud must921600. Deadline bounded independent of incoming audio.
        s=serial.Serial();s.port=a.port;s.baudrate=921600;s.timeout=.2;s.dtr=False;s.rts=False
        try:
            s.open()
            deadline=time.monotonic()+min(3600,max(1,a.seconds));buffer=bytearray();log_bytes=0
            with (c.directory/'serial-private.log').open('wb') as log:
                while time.monotonic()<deadline:
                    chunk=s.read(4096)
                    if not chunk:continue
                    if log_bytes+len(chunk)>LOG_CAP:c.capture_error='serial_log_cap_32MiB';break
                    log_bytes+=len(chunk)
                    log.write(chunk);buffer.extend(chunk)
                    while b'\n' in buffer:
                        line,_,tail=buffer.partition(b'\n');buffer=bytearray(tail);c.feed(line)
                    if len(buffer)>4096:c.bad+=1;buffer.clear()
                if buffer.startswith(b'@REF1 '):c.bad+=1 # truncated final record explicitly
        except (Exception,KeyboardInterrupt) as error:c.capture_error=type(error).__name__
        finally:
            if s.is_open:s.close()
    m=c.finish();print(json.dumps(dict(valid_records=m['valid_records'],bad_records=m['bad_records'],sessions=len(m['sessions']),manifest=str(c.directory/'manifest.json'))))
if __name__=='__main__':main()
