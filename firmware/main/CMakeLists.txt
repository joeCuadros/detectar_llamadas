idf_component_register(SRCS "firmware.c" "whisper_frontend.c" "whisper_selftest.c" "whisper_wire.c" "whisper_transport.c"
                    INCLUDE_DIRS "."
                    REQUIRES espressif__esp-dsp
                    PRIV_REQUIRES bt esp_timer esp_ringbuf nvs_flash)
