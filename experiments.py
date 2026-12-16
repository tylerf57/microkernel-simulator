#!/usr/bin/env python3
"""Compile, execute 16 configurations, verify accounting, and save raw measurements."""
import csv, io, json, pathlib, subprocess
ROOT = pathlib.Path(__file__).resolve().parent
BASE = dict(line=8, l1=8, w1=8, l2=32, w2=2, l3=64, w3=1, tlb=2, policy='FIFO', quantum=20000)
VARIANTS = [
 ('C01_baseline', {}), ('C02_l1_double', dict(l1=16,w1=16)),
 ('C03_l2_double', dict(l2=64)), ('C04_l3_double', dict(l3=128)),
 ('C05_l1_direct', dict(w1=1)), ('C06_l2_fully_assoc', dict(w2=32)),
 ('C07_l3_4way', dict(w3=4)),
 ('C08_line4_equal_capacity', dict(line=4,l1=16,w1=16,l2=64,l3=128)),
 ('C09_line16_equal_capacity', dict(line=16,l1=4,w1=4,l2=16,l3=32)),
 ('C10_lru', dict(policy='LRU')), ('C11_no_l2', dict(l2=0)),
 ('C12_no_l3', dict(l3=0)), ('C13_tlb16', dict(tlb=16)),
 ('C14_quantum5000', dict(quantum=5000)), ('C15_quantum80000', dict(quantum=80000)),
 ('C16_combined', dict(line=16,l1=8,w1=4,l2=32,w2=4,l3=64,w3=4,tlb=16,policy='LRU')),
]
def main():
 (ROOT/'build').mkdir(exist_ok=True); (ROOT/'results').mkdir(exist_ok=True)
 sources = sorted(str(p) for folder in ['src','test'] for p in (ROOT/folder).glob('*.java'))
 subprocess.run(['javac','--release','11','-Xlint:all','-d',str(ROOT/'build'),*sources],check=True)
 logs=[]
 for test, flags in [('MicrokernelTests',[]),('Part3Tests',[]),('Part4Tests',[]),('Part5Tests',[]),('Part5Tests',['-Dmk.policy=LRU'])]:
  run=subprocess.run(['java',*flags,'-cp',str(ROOT/'build'),test],check=True,text=True,capture_output=True)
  logs.append('$ '+test+' '+' '.join(flags)+'\n'+run.stdout+run.stderr)
 rows=[]; configs=[]
 for name, overrides in VARIANTS:
  config=dict(BASE,**overrides); configs.append(dict(config=name,**config))
  command=['java',*[f'-Dmk.{k}={v}' for k,v in config.items()],'-cp',str(ROOT/'build'),'Part5Experiments',name]
  result=subprocess.run(command,check=True,text=True,capture_output=True)
  batch=list(csv.DictReader(io.StringIO(result.stdout)))
  assert len(batch)==9
  for row in batch:
   assert sum(int(row[c+'_cycles']) for c in ['l1','l2','l3','tlb','memory'])==int(row['total_cycles'])
   assert sum(int(row[c+'_transistors']) for c in ['l1','l2','l3','tlb'])==int(row['design_transistors'])
   assert int(row['total_transistors'])==int(row['design_transistors'])+int(row['memory_transistors'])
   assert int(row['tlb_cycles'])==200*int(row['tlb_misses'])
   assert int(row['memory_cycles'])==200*(int(row['memory_reads'])+int(row['memory_writes']))
  rows.extend(batch); print(name, 'verified', flush=True)
 # Identical traces produce identical final data under every configuration and schedule.
 for workload in {r['workload'] for r in rows}:
  assert len({(r['checksum'],r['accesses']) for r in rows if r['workload']==workload})==1
 def write_csv(filename, data):
  with (ROOT/'results'/filename).open('w',newline='') as f:
   writer=csv.DictWriter(f,fieldnames=list(data[0]));writer.writeheader();writer.writerows(data)
 write_csv('measurements.csv',rows);write_csv('configurations.csv',configs)
 baseline={r['workload']:int(r['total_cycles']) for r in rows if r['config']=='C01_baseline'}
 summaries=[]
 for config in configs:
  group=[r for r in rows if r['config']==config['config']]
  mixed=next(r for r in group if r['workload']=='mixed_all_eight')
  alone=sum(int(r['total_cycles']) for r in group if r['workload']!='mixed_all_eight')
  summaries.append(dict(config=config['config'],design_transistors=mixed['design_transistors'],quantum_cycles=config['quantum'],independent_cycles_sum=alone,mixed_cycles=mixed['total_cycles'],mixed_vs_independent_ratio=f"{int(mixed['total_cycles'])/alone:.4f}",mixed_speedup_vs_baseline=f"{baseline['mixed_all_eight']/int(mixed['total_cycles']):.4f}",mixed_dispatches=mixed['dispatches']))
 write_csv('summary.csv',summaries)
 (ROOT/'results'/'validation.txt').write_text('\n'.join(logs)+'\nPASS: 144 runs; component totals, refill charges, memory charges, and cross-configuration checksums verified.\nAll runs verify reads and final physical working-set contents.\n')
 (ROOT/'results'/'environment.txt').write_text(subprocess.run(['java','-version'],capture_output=True,text=True).stderr+'\nJava source target: 11\nPython: '+__import__('sys').version+'\n')
if __name__=='__main__': main()
