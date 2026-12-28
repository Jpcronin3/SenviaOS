import struct
import os

EOSOPCODE = 255

class TVM:
    def __init__(self):
        self.A = 0             # Accumulator
        self.Z = 0             # Zero Flag
        self.N = 0             # Not used
        self.P = 0             # Program Counter (instruction index)
        self.memory = [0] * 256 # Data memory (DATA)
        self.instructions = [] # List of (op, g, b) tuples
        self.steps = 0

    def loadtvm(self, path):
        if not os.path.exists(path):
            raise FileNotFoundError(f"Binary file not found: {path}")
            
        with open(path, "rb") as f:
            magic = f.read(4)
            if magic != b"SNVA":
                raise ValueError("Security Interlock: Invalid magic signature.")
                
            _version = struct.unpack("<H", f.read(2))[0]
            _dimension = struct.unpack("B", f.read(1))[0]
            
            # Read instructions (each is 3 bytes)
            self.instructions = []
            while True:
                payload = f.read(3)
                if not payload or len(payload) < 3:
                    break
                r, g, b = struct.unpack("BBB", payload)
                self.instructions.append((r, g, b))

    def run(self, max_steps=10000):
        self.steps = 0
        self.P = 0
        self.A = 0
        self.Z = 0
        self.N = 0
        
        while self.steps < max_steps:
            if self.P < 0 or self.P >= len(self.instructions):
                break
                
            op, g, b = self.instructions[self.P]
            self.steps += 1
            
            # In our mapping example:
            # 0x02 is HLT, RINGS_EOS (255) is EOS
            if op == 0x02 or op == EOSOPCODE: # HLT or EOS
                break
                
            elif op == 0x01: # NOP
                self.P += 1
                
            elif op == 0x04: # INC
                self.A = (self.A + 1) & 0xFF
                self.Z = 1 if self.A == 0 else 0
                self.P += 1
                
            elif op == 0x08: # DEC
                self.A = (self.A - 1) & 0xFF
                self.Z = 1 if self.A == 0 else 0
                self.P += 1
                
            elif op == 0x10: # JZ
                if self.Z == 1:
                    # G contains the target jump address index (instruction index)
                    self.P = g
                else:
                    self.P += 1
                    
            elif op == 0x20: # JNZ
                if self.Z == 0:
                    self.P = g
                else:
                    self.P += 1
                    
            elif op == 0x40: # ST
                self.memory[g] = self.A
                self.P += 1
                
            elif op == 0x80: # LD
                self.A = self.memory[g]
                self.Z = 1 if self.A == 0 else 0
                self.P += 1
                
            else:
                # EOL or unmapped Null cell
                self.P += 1
                
        return {
            "A": self.A,
            "Z": self.Z,
            "N": self.N,
            "P": self.P,
            "steps": self.steps,
            "memory_snapshot": list(self.memory)
        }
