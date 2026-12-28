all: senvia_proto.img

boot/boot_stage1.bin: boot/boot_stage1.asm
	nasm -f bin $< -o $@

boot/boot_stage2.bin: boot/boot_stage2.asm
	nasm -f bin $< -o $@

kernel/kernel.bin: kernel/entry.asm kernel/kernel.c kernel/console.c kernel/environment.c kernel/linker.ld
	gcc -ffreestanding -mcmodel=large -mno-red-zone -mno-mmx -mno-sse -mno-sse2 -c kernel/kernel.c -o kernel.o
	gcc -ffreestanding -mcmodel=large -mno-red-zone -mno-mmx -mno-sse -mno-sse2 -c kernel/console.c -o console.o
	gcc -ffreestanding -mcmodel=large -mno-red-zone -mno-mmx -mno-sse -mno-sse2 -c kernel/environment.c -o environment.o
	nasm -f elf64 kernel/entry.asm -o entry.o
	ld -T kernel/linker.ld -o kernel.elf entry.o kernel.o console.o environment.o
	objcopy -O binary kernel.elf $@

senvia_proto.img: boot/boot_stage1.bin boot/boot_stage2.bin kernel/kernel.bin
	dd if=/dev/zero of=$@ bs=512 count=2048
	dd if=boot/boot_stage1.bin of=$@ conv=notrunc
	dd if=boot/boot_stage2.bin of=$@ bs=512 seek=1 conv=notrunc
	dd if=kernel/kernel.bin of=$@ bs=512 seek=2 conv=notrunc

run: senvia_proto.img
	qemu-system-x86_64 -drive file=senvia_proto.img,format=raw -m 256M -serial stdio
