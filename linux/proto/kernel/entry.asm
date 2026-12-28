; ==============================================================================
; SenviaOS - Kernel Entry and GRUB Multiboot 1 Header Specification
; File: entry.asm
; ==============================================================================

BITS 32                 ; Multiboot starts in 32-bit protected mode

GLOBAL kernel_entry
GLOBAL multiboot_header

SECTION .text

align 4
multiboot_header:
    dd 0x1BADB002       ; Magic number (Multiboot 1)
    dd 0x00000007       ; Flags: page-aligned modules, memory maps, video mode info
    dd -(0x1BADB002 + 0x00000007) ; Checksum

    ; Graphics mode configuration block (valid only if bit 2 of flags is set)
    dd 0                ; Header address offsets (unused for ELF)
    dd 0
    dd 0
    dd 0
    dd 0
    dd 0                ; Mode type (0 = linear graphics)
    dd 1024             ; Requested width
    dd 768              ; Requested height
    dd 32               ; Requested depth (32-bit RGB888)

kernel_entry:
    ; Establish basic kernel execution stack
    mov esp, 0x00200000

    ; Transition to 64-bit Long Mode can be done here.
    ; For initial Multiboot compatibility, we call our 32-bit freestanding C kmain.
    extern kmain
    call kmain

.hang:
    cli
    hlt
    jmp .hang
