cmake_minimum_required(VERSION 3.22.1)
project("senviapty" LANGUAGES C)

add_library(senviapty SHARED
    senvia_pty.c
    senvia_audio_dsp.c
    senvia_vdj_mpeg_codec.c
    senvia_tvm_shinbashira.c
)
target_compile_options(senviapty PRIVATE -std=c11 -Wall -Wextra -Werror -O2)
# 16 KB memory page alignment required by Android 15 (16KB kernels) and Android 16 (API 36)
target_link_options(senviapty PRIVATE "-Wl,-z,max-page-size=16384")

find_library(log-lib log)
target_link_libraries(senviapty ${log-lib} m)
