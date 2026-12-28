#include "console.h"
#include "environment.h"

void kmain(void) {
    console_init();
    env_init();

    console_puts("⟐ SENVIA PROTO v0.0.1\n");
    console_puts("Enter ritual:\n");

    for (;;) {
        char buf[64];
        console_readline(buf, sizeof(buf));
        env_ritual(buf);
    }
}
