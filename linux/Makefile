export PATH := /opt/local/bin:/opt/homebrew/bin:/usr/local/bin:$(PATH)
CC ?= gcc
CFLAGS ?= -std=c11 -O2 -Wall -Wextra -Werror
BUILD_DIR := build

C11_BINS := \
	$(BUILD_DIR)/senvia_rpi_motor_pid \
	$(BUILD_DIR)/senvia_quadrivium_grove \
	$(BUILD_DIR)/senvia_rigid_body_physics \
	$(BUILD_DIR)/senvia_vdj_audio_dsp \
	$(BUILD_DIR)/senvia_sentia_mind_guard \
	$(BUILD_DIR)/senvia_photo_obj_braille \
	$(BUILD_DIR)/senvia_glyphstream_ledger \
	$(BUILD_DIR)/senvia_theme_engine \
	$(BUILD_DIR)/senvia_media_player_dsp \
	$(BUILD_DIR)/senvia_cluster_scheduler \
	$(BUILD_DIR)/senvia_tvm_shinbashira

.PHONY: all test os-rpi os-l64-601 os-lhpup-503 os-macmini os-all os-verify isos release-zip sd-list sd-poll sd-stage-rpi sd-stage-601 sd-stage-503 sd-stage-macmini oss-poll oss-fetch-rpi oss-fetch-601 oss-fetch-503 clean

all: $(C11_BINS)

$(BUILD_DIR)/%: src/%.c
	@mkdir -p $(BUILD_DIR)
	$(CC) $(CFLAGS) $< -o $@ -lm

test: $(C11_BINS)
	./$(BUILD_DIR)/senvia_rpi_motor_pid --self-test
	./$(BUILD_DIR)/senvia_rpi_motor_pid --hil-test
	./$(BUILD_DIR)/senvia_quadrivium_grove --self-test
	./$(BUILD_DIR)/senvia_rigid_body_physics --self-test
	./$(BUILD_DIR)/senvia_vdj_audio_dsp --self-test
	./$(BUILD_DIR)/senvia_sentia_mind_guard --self-test
	./$(BUILD_DIR)/senvia_photo_obj_braille --self-test
	./$(BUILD_DIR)/senvia_glyphstream_ledger --self-test
	./$(BUILD_DIR)/senvia_theme_engine --self-test
	./$(BUILD_DIR)/senvia_media_player_dsp --self-test
	./$(BUILD_DIR)/senvia_cluster_scheduler --self-test
	./$(BUILD_DIR)/senvia_tvm_shinbashira --self-test
	(cd core_packages/visual_compiler && python3 tvmtestsuite.py)
	python3 core_packages/physical_compute/spectrum_manager.py verify --config core_packages/senvia_config.json
	python3 senvia_rpi_server.py --self-test
	python3 senvia_os_shell.py --self-test
	python3 senvia_media_player.py --self-test
	python3 senvia_cluster_mesh.py --self-test

os-rpi:
	sh os_builder/build_rpi_mariner601_img.sh

os-l64-601:
	sh os_builder/remaster_lighthouse64_601.sh

os-lhpup-503:
	sh os_builder/remaster_lighthouse_503_x86.sh

os-macmini:
	sh os_builder/build_senvia_sfs.sh macmini-lts-x64

os-all: os-rpi os-l64-601 os-lhpup-503 os-macmini

sd-list:
	python3 os_builder/build_sd_card_os.py --list-disks

sd-poll:
	python3 os_builder/build_sd_card_os.py --poll-check --target all

sd-stage-rpi:
	python3 os_builder/build_sd_card_os.py --target rpi-arm64 --fetch --savefile-mb 512

sd-stage-601:
	python3 os_builder/build_sd_card_os.py --target x86_64-l64-601 --fetch

sd-stage-503:
	python3 os_builder/build_sd_card_os.py --target x86-lhpup-503 --fetch

sd-stage-macmini:
	python3 os_builder/build_sd_card_os.py --target macmini-lts-x64 --fetch --gpt --savefile-mb 512

oss-poll:
	sh os_builder/fetch_mariner_oss_suite.sh --poll-check --target all

oss-fetch-rpi:
	sh os_builder/fetch_mariner_oss_suite.sh --target rpi-arm64 --with-gguf

oss-fetch-601:
	sh os_builder/fetch_mariner_oss_suite.sh --target x86_64-l64-601 --with-gguf

oss-fetch-503:
	sh os_builder/fetch_mariner_oss_suite.sh --target x86-lhpup-503

os-verify:
	python3 os_builder/verify_os_builder.py

isos:
	python3 os_builder/build_all_isos_and_zip.py --target all --no-zip

release-zip:
	python3 os_builder/build_all_isos_and_zip.py --target all

clean:
	rm -rf $(BUILD_DIR) dist
