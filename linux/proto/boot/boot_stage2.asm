BITS 16
ORG 0x8000

%define KERNEL_LOAD 0x00100000
%define KERNEL_SECTORS 32
%define KERNEL_LBA 2

start2:
    mov si, kernel_packet
    mov ah, 0x42
    int 0x13
    jc .fail

    jmp KERNEL_LOAD

.fail:
    mov si, msg_fail
.print:
    lodsb
    or al, al
    jz .halt
    mov ah, 0x0E
    int 0x10
    jmp .print
.halt:
    hlt
    jmp .halt

kernel_packet:
    db 0x10
    db 0
    dw KERNEL_LOAD & 0xFFFF
    dw (KERNEL_LOAD >> 16) & 0xFFFF
    dd KERNEL_LBA
    dd KERNEL_SECTORS

msg_fail:
    db "⟟ KERNEL LOAD FAIL",0
