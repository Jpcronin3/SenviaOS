BITS 16
ORG 0x7C00

start:
    cli
    xor ax, ax
    mov ds, ax
    mov es, ax
    mov ss, ax
    mov sp, 0x7C00

    mov si, disk_packet
    mov ah, 0x42
    int 0x13
    jc boot_error

    jmp 0x0000:0x8000

boot_error:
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

disk_packet:
    db 0x10
    db 0
    dw 0x8000
    dw 0
    dd 1
    dd 1

msg_fail:
    db "⟟ SENVIA BOOT FAIL",0

times 510-($-$$) db 0
dw 0xAA55
