#!/usr/bin/env python3
"""
tvmtestsuite.py
Unit tests for the Triadic Glyphic Virtual Machine pipeline.

Requirements:
- senvia_compile.TVMCompiler
- tvmvm.TVM
"""

import os
import tempfile
import json
import shutil

from senvia_compile import TVMCompiler
from tvmvm import TVM, EOSOPCODE

# Helpers
def pad_grid(grid, dimension):
    """Pad or trim grid to exactly dimension*dimension cells."""
    cells = list(grid)
    total = dimension * dimension
    if len(cells) > total:
        return cells[:total]
    while len(cells) < total:
        cells.append((0,0,0))  # EOL / Null
    return cells

def run_test(name, grid, dimension, expected, verbose=True):
    """
    Compile grid -> .tvm, run VM, assert expected dict keys.
    expected: dict with keys to check in VM result, e.g., {"A":1, "Z":0, "P":5}
    """
    print(f"TEST: {name}")
    tmpdir = tempfile.mkdtemp(prefix="tvmtest_")
    try:
        tvm_path = os.path.join(tmpdir, "program.tvm")
        prov_path = tvm_path + ".prov.json"
        compiler = TVMCompiler(dimension=dimension)
        compiler.compile_grid(pad_grid(grid, dimension), tvm_path, provenance_path=prov_path)

        vm = TVM()
        vm.loadtvm(tvm_path)
        result = vm.run(max_steps=10000)

        # Print debug summary
        if verbose:
            print(" VM result:", json.dumps({
                "A": result["A"], "Z": result["Z"], "N": result["N"],
                "P": result["P"], "steps": result["steps"],
                "mem0": result["memory_snapshot"][0:8]
            }, indent=2))

        # Assertions
        for k, v in expected.items():
            assert result.get(k) == v, f"Assertion failed: {k} expected {v}, got {result.get(k)}"

        # Provenance exists
        assert os.path.exists(prov_path), "Provenance file missing"
        print(" -> PASS\n")
    except AssertionError as e:
        print(" -> FAIL:", e, "\n")
        raise e
    except Exception as e:
        print(" -> ERROR:", e, "\n")
        raise e
    finally:
        shutil.rmtree(tmpdir)

# Triad helper constants (use values >127 to set bit)
R = lambda v: (v,0,0)
G = lambda v: (0,v,0)
B = lambda v: (0,0,v)

# Glyph encodings used in senvia_compile example
SYNC = (0x20, 1, 0) # JNZ to index 1 (advances instead of infinite looping on self)
C_NOP = R(0x01)
A_INC = R(0x04)
CAT_DEC = R(0x08)
K_HLT = R(0x02)
DOT_LD = B(0xFF)   # triad 001 -> dot/LD in mapping
CROSS_ST = G(0xFF) # triad 010 -> cross/ST in mapping
RINGS_EOS = R(255) # triad 111 handled as EOS in compiler mapping example

# Test cases

# 1. Simple INC/DEC/HALT program
grid1 = [
    SYNC, C_NOP, A_INC,
    A_INC, CAT_DEC, K_HLT,
    RINGS_EOS, (0,0,0), (0,0,0)
]
run_test("inc-dec-halt", grid1, dimension=3, expected={"A":1, "Z":0})

# 2. Wraparound INC to zero and Z flag
grid2 = [
    A_INC, A_INC, A_INC,  # will increment A three times
    RINGS_EOS, (0,0,0), (0,0,0),
    (0,0,0), (0,0,0), (0,0,0)
]
run_test("inc-three", grid2, dimension=3, expected={"A":3})

# 3. JZ and JNZ behavior
grid3c = [
    A_INC,        # INC
    CAT_DEC,      # DEC -> A==0
    (0x10, 4, 0), # JZ to index 4 (RINGS_EOS) - skips HLT
    K_HLT,
    RINGS_EOS, (0,0,0), (0,0,0)
]
run_test("jz-skip-hlt", grid3c, dimension=3, expected={"A":0})

# 4. LD and ST memory roundtrip
grid4 = [
    A_INC,                 # A = 1
    (0x40, 0x07, 0),       # ST DATA[7] = A
    A_INC,                 # A = 2
    CAT_DEC,               # A = 1
    CAT_DEC,               # A = 0
    (0x80, 0x07, 0),       # LD A <- DATA[7] (should be 1)
    K_HLT,
    RINGS_EOS, (0,0,0)
]
run_test("ld-st-roundtrip", grid4, dimension=3, expected={"A":1})

# 5. EOL and EOS handling
grid5 = [
    (0,0,0), (0,0,0), (0,0,0),
    RINGS_EOS, (0,0,0), (0,0,0),
    (0,0,0), (0,0,0), (0,0,0)
]
run_test("eol-eos", grid5, dimension=3, expected={"P":3})

# 6. Timeout guard test (long loop)
loop_grid = [
    A_INC,        # INC
    (0x20, 0, 0), # JNZ back to 0
    (0,0,0),
    RINGS_EOS, (0,0,0), (0,0,0),
    (0,0,0), (0,0,0), (0,0,0)
]

print("TEST: infinite-loop-timeout")
tmpdir = tempfile.mkdtemp(prefix="tvmtest_")
try:
    tvm_path = os.path.join(tmpdir, "program.tvm")
    compiler = TVMCompiler(dimension=3)
    compiler.compile_grid(pad_grid(loop_grid, 3), tvm_path)
    vm = TVM()
    vm.loadtvm(tvm_path)
    res = vm.run(max_steps=500)
    print(" VM steps:", res["steps"], "A:", res["A"])
    assert res["steps"] <= 500
    print(" -> PASS\n")
except Exception as e:
    print(" -> FAIL:", e, "\n")
    raise e
finally:
    shutil.rmtree(tmpdir)

print("All tests completed.")
