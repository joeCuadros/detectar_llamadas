idf_component_register(SRCS "firmware.c" "dsp_frontend.c" "dsp_selftest.c" "dsp_stage1.c"
                           "whisper_frontend.c" "whisper_selftest.c" "whisper_wire.c" "whisper_transport.c" "audio_reference.c" "vad_wire.c" "vad_shadow.c"
                    INCLUDE_DIRS "."
                    REQUIRES espressif__esp-dsp
                    PRIV_REQUIRES bt esp_timer esp_wifi esp_netif esp_event nvs_flash lwip)
