# Microkernel simulator

A Java operating systems course project that simulates scheduling, message passing, a disk and filesystem, and paged virtual memory. The memory model tracks cycle costs for three cache levels, TLB refills and main memory.

## Reproduce the results

Use JDK 11+ and Python 3.8+ from the repository root.

```sh
sh run.sh --test
sh run.sh --demo
python3 experiments.py
```

The last command regenerates the CSVs and validation logs for 16 configurations and nine workloads. In the [mixed workload](results/summary.csv), the combined configuration used 10,944,294 simulated memory cycles compared with 17,864,673 for the baseline. It also nearly doubled the modeled transistor count. See [measurement assumptions](METHODS.txt) for the tradeoffs and scope of the timing model.
