import struct
import os

class TVMDisassembler:
    # Reverse mapping opcode value back to mnemonic
    OPCODE_MAP = {
        0x01: "NOP",
        0x02: "HLT",
        0x04: "INC",
        0x08: "DEC",
        0x10: "JZ",
        0x20: "JNZ",
        0x40: "ST",
        0x80: "LD"
    }

    def disassemble(self, input_path):
        print(f"\n[DISASM] Loading T-VM Binary from: {input_path}")
        if not os.path.exists(input_path):
            print(f"[Error] File not found: {input_path}")
            return
            
        with open(input_path, "rb") as f:
            # 1. Read and parse header
            magic = f.read(4)
            if magic != b"SNVA":
                print(f"[Error] Invalid Magic Signature: {magic}")
                return
                
            version = struct.unpack("<H", f.read(2))[0]
            dimension = struct.unpack("B", f.read(1))[0]
            
            print(f"  Header magic : {magic.decode('utf-8')}")
            print(f"  Header ver   : v{version:04d}")
            print(f"  Dimension    : {dimension}x{dimension} Grid")
            print("-" * 65)
            print(f"{'Address':<10} | {'Raw (R:G:B)':<15} | {'Mnemonic':<10} | {'Argument (Regula)':<15}")
            print("-" * 65)
            
            # 2. Decode Instructions
            idx = 0
            while True:
                payload = f.read(3)
                if not payload or len(payload) < 3:
                    break
                    
                r, g, b = struct.unpack("BBB", payload)
                
                # Check mapping
                mnemonic = self.OPCODE_MAP.get(r, "NULL")
                
                row = idx // dimension
                col = idx % dimension
                addr_str = f"[{row},{col}]"
                
                raw_str = f"({r:02X}:{g:02X}:{b:02X})"
                print(f"{addr_str:<10} | {raw_str:<15} | {mnemonic:<10} | {g:<15}")
                
                idx += 1
            print("-" * 65)

if __name__ == "__main__":
    disassembler = TVMDisassembler()
    disassembler.disassemble("program.tvm")
