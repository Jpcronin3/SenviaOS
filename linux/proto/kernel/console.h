#ifndef CONSOLE_H
#define SENVIA_CONSOLE_H

void console_init(void);
void console_puts(const char *s);
char console_getch(void);
void console_readline(char *buf, int max);
void console_draw_grid_ascii(void);
void console_draw_grid_graphics(void);

#endif
