#!/usr/bin/env python3
from __future__ import annotations
import argparse, copy, json, math, random, sys, time
from dataclasses import dataclass, field
from enum import Enum
from pathlib import Path
from typing import Dict, Optional

DEFAULT_SEED=0xA3F1C9B7
class Mode(str,Enum): SIMULATION='simulation'; HARDWARE='hardware'
class Status(str,Enum): IDLE='IDLE'; BUSY='BUSY'
@dataclass
class Lane:
    offset_hz:float; status:Status=Status.IDLE; job_id:Optional[str]=None
    snr_db:float=0.0; score:float=1.0; symbol_rate:float=20000.0; subcarriers:int=256
@dataclass
class Zone:
    name:str; center_frequency_hz:float; bandwidth_hz:float; lane_width_hz:float; device_id:str
    lanes:Dict[str,Lane]=field(default_factory=dict)
@dataclass
class Config:
    seed:int=DEFAULT_SEED; center_frequency_hz:float=2.45e9; bandwidth_hz:float=40e6
    lane_width_hz:float=5e6; snr_threshold_db:float=20.0; symbol_rate:float=20000.0
    subcarriers:int=256; include_5g_zone:bool=True
    @classmethod
    def load(cls,path:Path):
        d=json.loads(path.read_text()); p=d.get('physical_coprocessing',{}); s=d.get('sfs_volume',{}); a=d.get('spectral_alu',{})
        raw=a.get('seed',s.get('system_seed',DEFAULT_SEED)); seed=int(raw,0) if isinstance(raw,str) else int(raw)
        c=cls(seed=seed,center_frequency_hz=float(a.get('center_frequency_hz',p.get('center_frequency_hz',2.45e9))),bandwidth_hz=float(a.get('bandwidth_hz',p.get('bandwidth_span_hz',40e6))),lane_width_hz=float(a.get('lane_width_hz',p.get('default_lane_width_hz',5e6))),snr_threshold_db=float(a.get('snr_threshold_db',p.get('pilot_snr_threshold_db',20.0))),symbol_rate=float(a.get('symbol_rate',20000)),subcarriers=int(a.get('subcarriers',256)),include_5g_zone=bool(a.get('include_5g_zone',True)))
        c.validate(); return c
    def validate(self):
        if not (0<=self.seed<=0xffffffff): raise ValueError('seed must be uint32')
        if min(self.center_frequency_hz,self.bandwidth_hz,self.lane_width_hz,self.snr_threshold_db,self.symbol_rate)<=0: raise ValueError('spectral values must be positive')
        if self.subcarriers<=0 or not math.isclose(self.bandwidth_hz/self.lane_width_hz,round(self.bandwidth_hz/self.lane_width_hz),abs_tol=1e-9): raise ValueError('invalid lane geometry')
class SpectralALU:
    def __init__(self,c:Config):
        self.c=c; self.rng=random.Random(c.seed); self.job_counter=0; self.step=0
        self.zones={'ZONE_24G':self.zone('ZONE24G',c.center_frequency_hz,c.bandwidth_hz,c.lane_width_hz,'usrp0')}
        if c.include_5g_zone:self.zones['ZONE_5G']=self.zone('ZONE5G',5.80e9,80e6,c.lane_width_hz,'usrp1')
    def zone(self,name,center,width,lane_width,device):
        n=int(round(width/lane_width)); start=-width/2+lane_width/2
        lanes={f'LANE{i:02d}':Lane(start+i*lane_width,symbol_rate=self.c.symbol_rate,subcarriers=self.c.subcarriers) for i in range(n)}
        return Zone(name,center,width,lane_width,device,lanes)
    def calibrate(self):
        for z in self.zones.values():
            for l in z.lanes.values():
                phase=(l.offset_hz/self.c.lane_width_hz)*math.pi/4
                l.snr_db=max(5.0,min(35.0,18+6*math.sin(phase)+self.rng.uniform(-2,2)))
                l.score=max(.3,min(5.0,1+(l.snr_db-15)/10))
    def ops(self,l):
        penalty=1.0 if l.snr_db>=self.c.snr_threshold_db else max(.3,l.snr_db/self.c.snr_threshold_db)
        return 2.0*l.subcarriers*l.symbol_rate*penalty
    def allocate(self):
        zones=sorted(self.zones.items(),key=lambda x:(-sum(l.snr_db for l in x[1].lanes.values())/len(x[1].lanes),x[0]))
        for zk,z in zones:
            idle=sorted(((i,l) for i,l in z.lanes.items() if l.status==Status.IDLE),key=lambda x:(-x[1].score,-x[1].snr_db,x[0]))
            if idle:
                lid,l=idle[0]; self.job_counter+=1; l.status=Status.BUSY; l.job_id=f'job-{self.job_counter:06d}'; return zk,lid,l.job_id
        return None
    def release(self,zk,lid,jid):
        l=self.zones[zk].lanes[lid]
        if l.status!=Status.BUSY or l.job_id!=jid: raise RuntimeError('allocation ownership mismatch')
        l.status=Status.IDLE;l.job_id=None
    def drift(self):
        self.step+=1
        for z in self.zones.values():
            for l in z.lanes.values():
                l.snr_db=max(5,min(35,l.snr_db+self.rng.uniform(-.3,.3)));l.score=max(.3,min(5,1+(l.snr_db-15)/10))
    def snapshot(self):
        return {'seed':self.c.seed,'step':self.step,'jobs':self.job_counter,'zones':{zk:{'center_frequency_hz':z.center_frequency_hz,'device_id':z.device_id,'lanes':{lid:{'status':l.status.value,'job_id':l.job_id,'snr_db':round(l.snr_db,6),'score':round(l.score,6),'estimated_ops_per_second':round(self.ops(l) if l.status==Status.BUSY else 0,3)} for lid,l in sorted(z.lanes.items())}} for zk,z in sorted(self.zones.items())}}
def sequence(c):
    a=SpectralALU(c);a.calibrate(); active=[]
    for _ in range(8):
        p=a.allocate()
        if p:active.append(p)
    if active:a.release(*active.pop(0))
    a.allocate();a.drift();return a.snapshot()
def verify(c):
    try:c.validate();print(f'[SPECTRAL] Configuration: PASS - seed=0x{c.seed:08X}')
    except Exception as e:print(f'[SPECTRAL] Configuration: FAIL - {e}');return 1
    try:
        a=SpectralALU(c);a.calibrate();vals=[l.snr_db for z in a.zones.values() for l in z.lanes.values()]
        assert vals and all(5<=v<=35 for v in vals);print('[SPECTRAL] Calibration: PASS')
    except Exception as e:print(f'[SPECTRAL] Calibration: FAIL - {e}');return 2
    try:
        p=a.allocate();assert p;a.release(*p);print('[SPECTRAL] Allocation and Release: PASS')
    except Exception as e:print(f'[SPECTRAL] Allocation and Release: FAIL - {e}');return 3
    if sequence(c)!=sequence(copy.deepcopy(c)):print('[SPECTRAL] Deterministic Replay: FAIL');return 4
    print('[SPECTRAL] Deterministic Replay: PASS');print('[SPECTRAL] Spectral ALU Verification: PASS');return 0
def dashboard(c,steps,delay):
    a=SpectralALU(c);a.calibrate();[a.allocate() for _ in range(8)]
    for _ in range(steps):
        a.drift();print('\033[2J\033[H',end='');print(json.dumps(a.snapshot(),indent=2));time.sleep(delay)
    return 0
def main():
    p=argparse.ArgumentParser();p.add_argument('command',nargs='?',choices=['verify','snapshot','dashboard'],default='dashboard');p.add_argument('--config',type=Path,default=Path('senvia_config.json'));p.add_argument('--steps',type=int,default=20);p.add_argument('--delay',type=float,default=.1);a=p.parse_args()
    try:c=Config.load(a.config)
    except Exception as e:print(f'[SPECTRAL] Configuration: FAIL - {e}',file=sys.stderr);return 1
    if a.command=='verify':return verify(c)
    if a.command=='snapshot':x=SpectralALU(c);x.calibrate();[x.allocate() for _ in range(8)];print(json.dumps(x.snapshot(),indent=2,sort_keys=True));return 0
    return dashboard(c,a.steps,a.delay)
if __name__=='__main__':raise SystemExit(main())
