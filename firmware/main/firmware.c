#include "spp_telemetry.h"
/*
 * Puente de audio Bluetooth HFP -> Wi-Fi UDP
 * Target: ESP32 DevKit V1 (ESP32-WROOM-32), ESP-IDF v5.4.1
 *
 * Flujo:
 *   Celular (AG) --BT HFP/SCO--> ESP32 (HF client) --UDP--> Celular (hotspot, gateway)
 *
 * Audio: PCM 16-bit mono little-endian, 8 kHz (CVSD).
 */

#include <stdio.h>
#include <string.h>
#include <errno.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "freertos/queue.h"
#include "esp_random.h"
#include "esp_timer.h"
#include "audio_flow.h"
#include "audio_end.h"
#include "dsp_stage1.h"
#include "whisper_transport.h"
#include "vad_shadow.h"
#include "esp_spp_api.h"
#include "esp_heap_caps.h"
#include "esp_wifi.h"
#include "esp_netif.h"
#include "esp_event.h"
#include "esp_log.h"
#include "esp_system.h"
#include "nvs_flash.h"
#include "lwip/sockets.h"
#include "esp_bt.h"
#include "esp_bt_main.h"
#include "esp_bt_device.h"
#include "esp_gap_bt_api.h"
#include "esp_hf_client_api.h"

/* ---------------- Configuracion ---------------- */
#define WIFI_SSID            "POCO X5 Pro 5G"
#define WIFI_PASS            "Yuuki200"
#define UDP_PORT             5005

/* Dejar "" para usar automaticamente la IP del celular (gateway del hotspot).
 * Si quieres enviar a otra IP (por ejemplo tu PC), pon "192.168.43.50" */
#define UDP_TARGET_OVERRIDE  ""

#define BT_DEVICE_NAME       "ESP32"

#define AUDIO_QUEUE_FRAMES 24 /* <=11520 PCM bytes; never block Bluetooth */
#define HEADER_BYTES 24
static const char *TAG = "AUDIO_STREAM";
static QueueHandle_t s_audio_queue;
/* Created before Bluetooth callbacks; never deleted while BT is enabled. */
static TaskHandle_t s_audio_owner;
static portMUX_TYPE s_state_lock = portMUX_INITIALIZER_UNLOCKED;
static struct sockaddr_in s_dest_addr;
static bool s_network_ready, s_audio_active;
static uint32_t s_network_generation, s_session, s_sample_offset, s_boot_id;
/* Retain the last controller report after hangup; no audio bytes retained. */
static struct hf_client_pkt_status_nums s_last_sco_stats;
static uint32_t s_last_sco_session;
static uint16_t s_last_sco_handle;
static bool s_last_sco_valid;
static uint32_t s_bytes_in, s_bytes_dropped, s_zero_samples, s_callbacks, s_max_callback_gap_us;
static int64_t s_last_callback_us;
static uint32_t s_silence_credit, s_inactive_bytes, s_tx_pcm_bytes, s_tx_empty_fetches;
static audio_link_t s_audio_link;
static int s_call_phase, s_call_setup, s_call_held;
static uint32_t s_stats_request_session;
static uint16_t s_stats_request_handle;
_Static_assert(ESP_HF_CLIENT_AUDIO_STATE_CONNECTED == 2, "HFP state contract changed");
_Static_assert(ESP_HF_CLIENT_AUDIO_STATE_CONNECTED_MSBC == 3, "HFP codec contract changed");
static esp_bd_addr_t s_peer_bda;
static bool s_hfp_peer_valid;
static uint32_t s_hfp_peer_epoch;
static esp_bd_addr_t s_spp_peer_bda;
static audio_spp_gate_t s_spp_gate;
static bool s_spp_completion, s_spp_completion_ok;
static uint16_t s_spp_completed_len;
static uint32_t s_spp_completion_epoch;

/* Diagnostic observation only: current seq/epoch is NOT callback correlation. */
static spp_trace_t s_spp_trace;
static uint32_t s_trace_seq,s_trace_started;
static uint16_t s_trace_total,s_trace_cursor;
static uint8_t s_trace_wire;
static bool s_trace_enabled;
static void trace_locked(unsigned kind,uint32_t handle,int status,int length,bool accepted,bool critical) {
    if(!s_trace_enabled)return;
    uint32_t now=xTaskGetTickCount()*portTICK_PERIOD_MS;
    spp_trace_event_t e={.ms=now,.seq=s_trace_seq,.epoch=s_spp_gate.epoch,.handle=handle,
        .source=s_sample_offset,.age=s_trace_total?now-s_trace_started:0,.status=status,.length=length,
        .total=s_trace_total,.cursor=s_trace_cursor,.kind=kind,.wire=s_trace_wire,
        .flags=(s_spp_gate.connected?1:0)|(s_spp_gate.in_flight?2:0)|(s_spp_gate.congested?4:0),.accepted=accepted,.sco=s_audio_link.state};
    spp_trace_record(&s_spp_trace,e,critical);
}
static void trace_pending_clear(void) {
    portENTER_CRITICAL(&s_state_lock);
    s_trace_total=s_trace_cursor=0;s_trace_started=0;s_trace_wire=0;
    portEXIT_CRITICAL(&s_state_lock);
}
static void spp_trace_task(void *arg) {
    (void)arg;TickType_t last=xTaskGetTickCount();
    for(;;) {
        for(unsigned i=0;i<4;i++) {
            spp_trace_event_t e;portENTER_CRITICAL(&s_state_lock);
            bool got=spp_trace_take(&s_spp_trace,&e);portEXIT_CRITICAL(&s_state_lock);
            if(!got)break;
            ESP_LOGI("SPP_TRACE","event=%u ms=%lu observed_seq=%lu epoch=%lu handle=%lu status=%ld len=%ld accepted=%u wire=%u total=%u cursor=%u age=%lu source=%lu gate=%u SCO=%u",
                e.kind,(unsigned long)e.ms,(unsigned long)e.seq,(unsigned long)e.epoch,(unsigned long)e.handle,
                (long)e.status,(long)e.length,e.accepted,e.wire,e.total,e.cursor,(unsigned long)e.age,(unsigned long)e.source,e.flags,e.sco);
        }
        if(xTaskGetTickCount()-last>=pdMS_TO_TICKS(5000)) {
            uint32_t n[SPP_T_KINDS],cd,nd,anon,ignored; spp_trace_event_t first,current;bool valid;
            portENTER_CRITICAL(&s_state_lock);
            memcpy(n,s_spp_trace.counts,sizeof(n));cd=s_spp_trace.critical_drops;nd=s_spp_trace.normal_drops;
            anon=s_spp_trace.anonymous_errors;ignored=s_spp_trace.ignored_writes;first=s_spp_trace.first;valid=s_spp_trace.first_valid;
            uint32_t now=xTaskGetTickCount()*portTICK_PERIOD_MS;
            current=(spp_trace_event_t){.ms=now,.seq=s_trace_seq,.epoch=s_spp_gate.epoch,.handle=s_spp_gate.handle,
                .source=s_sample_offset,.total=s_trace_total,.cursor=s_trace_cursor,.wire=s_trace_wire,.sco=s_audio_link.state,
                .age=s_trace_total?now-s_trace_started:0,
                .flags=(s_spp_gate.connected?1:0)|(s_spp_gate.in_flight?2:0)|(s_spp_gate.congested?4:0)};
            portEXIT_CRITICAL(&s_state_lock);
            ESP_LOGI("SPP_TRACE","counts submit=%lu result=%lu write=%lu cong=%lu open=%lu close=%lu warn=%lu timeout=%lu anonymous_deferred=%lu ignored_write=%lu critical_drop=%lu sample_drop=%lu first_critical_valid=%u first_critical_event=%u first_critical_ms=%lu first_critical_status=%ld first_critical_handle=%lu",
                (unsigned long)n[0],(unsigned long)n[1],(unsigned long)n[2],(unsigned long)n[3],(unsigned long)n[4],(unsigned long)n[5],(unsigned long)n[6],(unsigned long)n[7],
                (unsigned long)anon,(unsigned long)ignored,(unsigned long)cd,(unsigned long)nd,valid,first.kind,(unsigned long)first.ms,(long)first.status,(unsigned long)first.handle);
            ESP_LOGI("SPP_TRACE","state ms=%lu observed_seq=%lu epoch=%lu handle=%lu wire=%u total=%u cursor=%u age=%lu source=%lu gate=%u SCO=%u rawq=%u",
                (unsigned long)current.ms,(unsigned long)current.seq,(unsigned long)current.epoch,(unsigned long)current.handle,
                current.wire,current.total,current.cursor,(unsigned long)current.age,(unsigned long)current.source,current.flags,current.sco,
                (unsigned)uxQueueMessagesWaiting(s_audio_queue));
            last=xTaskGetTickCount();
        }
        vTaskDelay(pdMS_TO_TICKS(100)?pdMS_TO_TICKS(100):1);
    }
}

static bool spp_transport_enabled(void) {
#ifdef CONFIG_AUDIO_TRANSPORT_SPP
    return true;
#else
    return false;
#endif
}

static bool whisper_mode(void) {
#ifdef CONFIG_AUDIO_WHISPER_FEATURES
    return true;
#else
    return false;
#endif
}

static void queue_source_end(const audio_frame_t *end,const char *reason) {
    if(!spp_transport_enabled())return;
    bool queued=whisper_mode()?whisper_transport_end(end):xQueueSend(s_audio_queue,end,0)==pdTRUE;
    ESP_LOGI(TAG,"Source EOS reason=%s session=%lu peer=%lu offset=%lu queued=%d",reason,
        (unsigned long)end->session,(unsigned long)end->peer_epoch,(unsigned long)end->sample_offset,queued);
    if(!queued)ESP_LOGW(TAG,"EOS reserved/queue capacity exhausted: receiver marks missing EOS");
}

static void spp_event_cb(esp_spp_cb_event_t event, esp_spp_cb_param_t *param) {
    switch (event) {
    case ESP_SPP_INIT_EVT:
        if (param->init.status == ESP_SPP_SUCCESS)
            ESP_ERROR_CHECK(esp_spp_start_srv(ESP_SPP_SEC_AUTHENTICATE, ESP_SPP_ROLE_SLAVE, 0, "Call PCM"));
        else ESP_LOGE(TAG, "SPP initialization failed status=%d", param->init.status);
        break;
    case ESP_SPP_SRV_OPEN_EVT: {
        portENTER_CRITICAL(&s_state_lock);
        bool reject = s_spp_gate.connected || (s_hfp_peer_valid && memcmp(s_peer_bda, param->srv_open.rem_bda, ESP_BD_ADDR_LEN));
        if (!reject) {
            audio_spp_open(&s_spp_gate, param->srv_open.handle);
            memcpy(s_spp_peer_bda, param->srv_open.rem_bda, ESP_BD_ADDR_LEN);
            s_spp_completion = false;
            trace_locked(SPP_T_OPEN,param->srv_open.handle,param->srv_open.status,0,true,false);
        }
        portEXIT_CRITICAL(&s_state_lock);
        if (reject) { ESP_LOGW(TAG, "Reject SPP peer: already owned or not HFP phone"); esp_spp_disconnect(param->srv_open.handle); }
        /* Connection metadata is logged by low-priority trace owner. */
        break;
    }
    case ESP_SPP_WRITE_EVT: {
        portENTER_CRITICAL(&s_state_lock);
        bool accepted = audio_spp_complete(&s_spp_gate, param->write.handle, param->write.cong);
        trace_locked(SPP_T_WRITE,param->write.handle,param->write.status,param->write.len,accepted,
            !accepted || param->write.status!=ESP_SPP_SUCCESS || param->write.len<=0 ||
            (s_trace_total && param->write.len<s_trace_total-s_trace_cursor));
        if (accepted) {
            s_spp_completed_len = param->write.len;
            s_spp_completion_ok = param->write.status == ESP_SPP_SUCCESS;
            s_spp_completion_epoch = s_spp_gate.epoch;
            s_spp_completion = true;
        }
        portEXIT_CRITICAL(&s_state_lock);
        break;
    }
    case ESP_SPP_CONG_EVT:
        portENTER_CRITICAL(&s_state_lock);
        audio_spp_congestion(&s_spp_gate, param->cong.handle, param->cong.cong);
        trace_locked(SPP_T_CONG,param->cong.handle,param->cong.status,param->cong.cong,
            s_spp_gate.connected && s_spp_gate.handle==param->cong.handle,param->cong.cong);
        portEXIT_CRITICAL(&s_state_lock);
        break;
    case ESP_SPP_CLOSE_EVT:
        portENTER_CRITICAL(&s_state_lock);
        trace_locked(SPP_T_CLOSE,param->close.handle,param->close.status,0,
            s_spp_gate.connected && s_spp_gate.handle==param->close.handle,false);
        audio_spp_close(&s_spp_gate, param->close.handle);
        portEXIT_CRITICAL(&s_state_lock);
        /* No UART IO on Bluetooth callback. */
        break;
    default: break;
    }
    /* Notifications are hints only: protected epochs/gate/completion remain
     * authoritative. Give AFTER locks, from task context, never block BT.
     * Counted notifications retain an event arriving just before owner waits. */
    if (s_audio_owner && (event == ESP_SPP_WRITE_EVT || event == ESP_SPP_CONG_EVT ||
                         event == ESP_SPP_SRV_OPEN_EVT || event == ESP_SPP_CLOSE_EVT))
        xTaskNotifyGive(s_audio_owner);
}

/* Shared state is published as one snapshot; socket/packet ownership stays on core 1. */
static void put32(uint8_t *p, uint32_t v) {
    p[0] = v; p[1] = v >> 8; p[2] = v >> 16; p[3] = v >> 24;
}
static void put16(uint8_t *p, uint16_t v) { p[0] = v; p[1] = v >> 8; }

/* ================= 1. Wi-Fi ================= */
static void wifi_event_handler(void *arg, esp_event_base_t base, int32_t id, void *data)
{
    if (base == WIFI_EVENT && id == WIFI_EVENT_STA_START) {
        /* Wi-Fi iniciado: conectar al hotspot */
        esp_wifi_connect();
    } else if (base == WIFI_EVENT && id == WIFI_EVENT_STA_DISCONNECTED) {
        /* Se perdio la conexion: limpiar bit y reintentar */
        portENTER_CRITICAL(&s_state_lock);
        s_network_ready = false;
        ++s_network_generation;
        portEXIT_CRITICAL(&s_state_lock);
        ESP_LOGW(TAG, "Wi-Fi desconectado, reconectando...");
        esp_wifi_connect();
    } else if (base == IP_EVENT && id == IP_EVENT_STA_GOT_IP) {
        ip_event_got_ip_t *ev = (ip_event_got_ip_t *)data;

        portENTER_CRITICAL(&s_state_lock);
        if (strlen(UDP_TARGET_OVERRIDE) > 0) {
            /* Destino fijo definido por el usuario */
            s_dest_addr.sin_addr.s_addr = inet_addr(UDP_TARGET_OVERRIDE);
        } else {
            /* El celular es el router: su IP es el gateway */
            s_dest_addr.sin_addr.s_addr = ev->ip_info.gw.addr;
        }

        s_dest_addr.sin_family = AF_INET;
        s_dest_addr.sin_port = htons(UDP_PORT);
        s_network_ready = true;
        ++s_network_generation;
        portEXIT_CRITICAL(&s_state_lock);

        char ip_str[16];
        snprintf(ip_str, sizeof(ip_str), IPSTR, IP2STR(&ev->ip_info.gw));
        ESP_LOGI(TAG, "Wi-Fi OK. Gateway (celular): %s -> UDP puerto %d", ip_str, UDP_PORT);

        /* Avisar a la tarea UDP que ya puede enviar */

    }
}

static void wifi_init(void)
{
    ESP_ERROR_CHECK(esp_netif_init());
    ESP_ERROR_CHECK(esp_event_loop_create_default());
    esp_netif_create_default_wifi_sta();

    wifi_init_config_t cfg = WIFI_INIT_CONFIG_DEFAULT();
    ESP_ERROR_CHECK(esp_wifi_init(&cfg));
    ESP_ERROR_CHECK(esp_wifi_set_storage(WIFI_STORAGE_RAM));  /* sin escrituras a flash */

    ESP_ERROR_CHECK(esp_event_handler_instance_register(WIFI_EVENT, ESP_EVENT_ANY_ID,
                                                        &wifi_event_handler, NULL, NULL));
    ESP_ERROR_CHECK(esp_event_handler_instance_register(IP_EVENT, IP_EVENT_STA_GOT_IP,
                                                        &wifi_event_handler, NULL, NULL));

    wifi_config_t wifi_config = {
        .sta = {
            .ssid = WIFI_SSID,
            .password = WIFI_PASS,
            .threshold.authmode = WIFI_AUTH_WPA2_PSK,
        },
    };
    ESP_ERROR_CHECK(esp_wifi_set_mode(WIFI_MODE_STA));
    ESP_ERROR_CHECK(esp_wifi_set_config(WIFI_IF_STA, &wifi_config));
    ESP_ERROR_CHECK(esp_wifi_start());

    /* Restore IDF's connected-station power policy for shared RF. This is a
     * measured coexistence trial, not a guarantee of SCO service under load. */
    esp_err_t ps_result = esp_wifi_set_ps(WIFI_PS_MIN_MODEM);
    ESP_LOGI(TAG, "Wi-Fi power policy set MIN_MODEM: %s", esp_err_to_name(ps_result));
    ESP_ERROR_CHECK(ps_result);
    wifi_ps_type_t applied_ps;
    ps_result = esp_wifi_get_ps(&applied_ps);
    ESP_LOGI(TAG, "Wi-Fi power policy readback: %s mode=%d expected=%d",
             esp_err_to_name(ps_result), ps_result == ESP_OK ? (int)applied_ps : -1, WIFI_PS_MIN_MODEM);
    ESP_ERROR_CHECK(ps_result);
    ESP_ERROR_CHECK(applied_ps == WIFI_PS_MIN_MODEM ? ESP_OK : ESP_ERR_INVALID_STATE);
    ESP_ERROR_CHECK(esp_wifi_set_bandwidth(WIFI_IF_STA, WIFI_BW_HT20));
}

/* ================= 2. Tarea UDP ================= */
static void udp_stream_task(void *arg)
{
    int sock = -1;
    uint32_t socket_generation = 0, sent_bytes = 0, send_errs = 0, discarded = 0;
    TickType_t last_log = xTaskGetTickCount(), last_error_log = 0;
    uint32_t send_retries = 0, failed_bytes = 0;
    int last_errno = 0;
    const char *error_stage = "none";
    uint32_t previous_in = 0, previous_sent = 0, previous_inactive = 0;
    audio_frame_t frame;
    uint8_t packet[HEADER_BYTES + AUDIO_FRAME_BYTES];
    ESP_LOGI(TAG, "Audio owner core=%d", xPortGetCoreID());
#if CONFIG_ESP_WIFI_TASK_PINNED_TO_CORE_1
    const int wifi_core = 1;
#else
    const int wifi_core = 0;
#endif
    ESP_LOGI(TAG, "Protocol cores WiFi=%d BTcontroller=%d BThost=%d",
             wifi_core,
             CONFIG_BTDM_CTRL_PINNED_TO_CORE, CONFIG_BT_BLUEDROID_PINNED_TO_CORE);
    while (1) {
        bool received = xQueueReceive(s_audio_queue, &frame, pdMS_TO_TICKS(30)) == pdTRUE;
        if (received) {
            /* Preserve callback/session boundaries until core 1. Coalesce only
             * contiguous samples; flush on gaps/session changes or <=30 ms. */
            TickType_t started = xTaskGetTickCount();
            audio_frame_t next;
            while (frame.length < AUDIO_FRAME_BYTES) {
                TickType_t elapsed = xTaskGetTickCount() - started;
                if (elapsed >= pdMS_TO_TICKS(30)) break;
                if (xQueuePeek(s_audio_queue, &next, pdMS_TO_TICKS(30) - elapsed) != pdTRUE) break;
                if (!audio_frame_append(&frame, &next)) break;
                xQueueReceive(s_audio_queue, &next, 0); /* only this task consumes */
            }
        }
        struct sockaddr_in dest;
        bool ready;
        uint32_t generation, session, bytes_in, dropped, zeros, callbacks, max_gap;
        uint32_t inactive_bytes, tx_pcm, tx_empty;
        audio_link_t link;
        int call_phase, call_setup, call_held;
        portENTER_CRITICAL(&s_state_lock);
        dest = s_dest_addr; ready = s_network_ready; generation = s_network_generation;
        session = s_session;
        bytes_in = s_bytes_in; dropped = s_bytes_dropped;
        zeros = s_zero_samples; callbacks = s_callbacks; max_gap = s_max_callback_gap_us;
        inactive_bytes = s_inactive_bytes; tx_pcm = s_tx_pcm_bytes; tx_empty = s_tx_empty_fetches;
        link = s_audio_link; call_phase = s_call_phase; call_setup = s_call_setup; call_held = s_call_held;
        portEXIT_CRITICAL(&s_state_lock);
        if (sock >= 0 && (!ready || socket_generation != generation)) {
            close(sock); sock = -1;
        }
        if (received && (!ready || frame.session != session)) {
            discarded += frame.length;
        } else if (received) {
            if (sock < 0) {
                sock = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
                if (sock < 0) { last_errno = errno; error_stage = "socket"; }
                if (sock >= 0) {
                    struct timeval timeout = {.tv_sec = 0, .tv_usec = 20000};
                    if (setsockopt(sock, SOL_SOCKET, SO_SNDTIMEO, &timeout, sizeof(timeout)) < 0) {
                        last_errno = errno; error_stage = "setsockopt";
                        close(sock); sock = -1;
                    }
                    socket_generation = generation;
                }
            }
            memcpy(packet, "PCM1", 4);
            put32(packet + 4, s_boot_id); put32(packet + 8, frame.session);
            put32(packet + 12, frame.sample_offset);
            put16(packet + 16, 8000); put16(packet + 18, frame.length);
            put32(packet + 20, 0); /* reserved flags */
            memcpy(packet + HEADER_BYTES, frame.pcm, frame.length);
            int r = -1;
            unsigned attempts = 0;
            if (sock >= 0) {
                do {
                    ++attempts;
                    r = sendto(sock, packet, HEADER_BYTES + frame.length, 0,
                               (struct sockaddr *)&dest, sizeof(dest));
                    if (r == HEADER_BYTES + frame.length) break;
                    last_errno = r < 0 ? errno : EIO;
                    error_stage = "sendto";
                    if (!audio_send_retry(last_errno, attempts)) break;
                    ++send_retries;
                    vTaskDelay(pdMS_TO_TICKS(5) ? pdMS_TO_TICKS(5) : 1);
                    portENTER_CRITICAL(&s_state_lock);
                    bool same_network = s_network_ready && s_network_generation == generation;
                    portEXIT_CRITICAL(&s_state_lock);
                    if (!same_network) { last_errno = ENETDOWN; break; }
                } while (true);
            }
            if (r != HEADER_BYTES + frame.length) {
                ++send_errs;
                failed_bytes += frame.length;
                if (send_errs == 1 || xTaskGetTickCount() - last_error_log >= pdMS_TO_TICKS(5000)) {
                    ESP_LOGW(TAG, "UDP failure stage=%s errno=%d (%s) bytes=%u attempts=%u",
                             error_stage, last_errno, strerror(last_errno), frame.length, attempts);
                    last_error_log = xTaskGetTickCount();
                }
                /* Backpressure does not invalidate a UDP socket. Avoid repeated
                 * close/recreate churn while radio/TX buffers are temporarily busy. */
                if (sock >= 0 && !audio_send_transient(last_errno)) { close(sock); sock = -1; }
            } else sent_bytes += frame.length;
        }
        if (xTaskGetTickCount() - last_log >= pdMS_TO_TICKS(5000)) {
            ESP_LOGI(TAG, "in=%lu dropped=%lu offline/stale=%lu sent=%lu send_err=%lu queue=%u heap=%lu",
                     (unsigned long)bytes_in, (unsigned long)dropped, (unsigned long)discarded,
                     (unsigned long)sent_bytes, (unsigned long)send_errs,
                     (unsigned)uxQueueMessagesWaiting(s_audio_queue), (unsigned long)esp_get_free_heap_size());
            ESP_LOGI(TAG, "UDP retries=%lu failed_bytes=%lu last_stage=%s last_errno=%d",
                     (unsigned long)send_retries, (unsigned long)failed_bytes, error_stage, last_errno);
            ESP_LOGI(TAG, "BT PCM callbacks=%lu zero_samples=%lu max_gap_us=%lu",
                     (unsigned long)callbacks, (unsigned long)zeros, (unsigned long)max_gap);
            ESP_LOGI(TAG, "phase call=%d setup=%d held=%d SCO=%u handle=%u session=%lu inactive=%lu rx_delta=%lu inactive_delta=%lu sent_delta=%lu tx_pcm=%lu tx_empty=%lu largest_internal=%lu",
                     call_phase, call_setup, call_held, link.state, link.handle, (unsigned long)session,
                     (unsigned long)inactive_bytes, (unsigned long)(bytes_in - previous_in),
                     (unsigned long)(inactive_bytes - previous_inactive), (unsigned long)(sent_bytes - previous_sent),
                     (unsigned long)tx_pcm, (unsigned long)tx_empty,
                     (unsigned long)heap_caps_get_largest_free_block(MALLOC_CAP_INTERNAL | MALLOC_CAP_8BIT));
            previous_in = bytes_in; previous_inactive = inactive_bytes; previous_sent = sent_bytes;
            if (!audio_link_active(&link)) {
                portENTER_CRITICAL(&s_state_lock);
                struct hf_client_pkt_status_nums retained = s_last_sco_stats;
                uint32_t retained_session = s_last_sco_session;
                uint16_t retained_handle = s_last_sco_handle;
                bool valid = s_last_sco_valid;
                portEXIT_CRITICAL(&s_state_lock);
                if (valid) ESP_LOGI(TAG, "SCO last session=%lu handle=%u rx=%lu correct=%lu err=%lu none=%lu lost=%lu tx=%lu discarded=%lu",
                    (unsigned long)retained_session, retained_handle, (unsigned long)retained.rx_total,
                    (unsigned long)retained.rx_correct, (unsigned long)retained.rx_err,
                    (unsigned long)retained.rx_none, (unsigned long)retained.rx_lost,
                    (unsigned long)retained.tx_total, (unsigned long)retained.tx_discarded);
            }
            if (audio_link_active(&link)) {
                portENTER_CRITICAL(&s_state_lock);
                s_stats_request_session = session; s_stats_request_handle = link.handle;
                portEXIT_CRITICAL(&s_state_lock);
                esp_err_t query = esp_hf_client_pkt_stat_nums_get(link.handle);
                if (query != ESP_OK) ESP_LOGW(TAG, "SCO stats query failed: %s", esp_err_to_name(query));
            }
            last_log = xTaskGetTickCount();
        }
    }
}

/* SDK WRITE_EVT carries only RFCOMM handle, not an application epoch. CLOSE_EVT
 * invalidates the gate before accepting a new flight; callbacks are serialized by
 * Bluedroid. Epoch protects our API return/completion publication. A hypothetically
 * delayed WRITE for a reused numeric handle cannot be distinguished by this API;
 * we never keep a flight across disconnect or reinitialize SPP at runtime.
 * Single SPP flight on core 1. Partial WRITE events advance a byte cursor in
 * the SAME wire frame; no Bluetooth callback waits or consumes the PCM queue. */
static void spp_stream_task(void *arg) {
    uint8_t packet[MEL_HEADER_BYTES + MEL_MAX_PAYLOAD];
    uint16_t total = 0, cursor = 0, pending_pcm = 0;
    bool pending_requires_peer = false, pending_vad = false;
    unsigned mel_burst = 0;
    uint32_t vad_packets = 0, vad_wire_bytes = 0;
    uint32_t mel_eos_received=0,mel_eos_sent=0,mel_eos_offline=0;
    uint32_t vad_eos_received=0,vad_eos_sent=0,vad_eos_offline=0;
    bool pending_eos=false;
    uint32_t packet_epoch = 0, packet_peer_epoch = 0, sent = 0, failed = 0, errors = 0, offline = 0, sent_wire = 0;
    TickType_t last_log = xTaskGetTickCount(), last_tx = 0, flight_started = 0;
    audio_spp_watchdog_t watchdog = {0};
    ESP_LOGI(TAG, "Audio owner core=%d transport=SPP wire=%s; Wi-Fi radio NOT initialized", xPortGetCoreID(),whisper_mode()?"MEL1":"PCM1");
    while (true) {
        audio_spp_gate_t gate;
        audio_link_t link;
        uint32_t session, offset, peer_epoch, bytes_in, dropped, zeros, callbacks, tx_pcm, tx_empty, inactive, max_gap;
        bool same_peer, completed, completion_ok;
        uint16_t completed_len;
        uint32_t completion_epoch;
        portENTER_CRITICAL(&s_state_lock);
        s_trace_total=total;s_trace_cursor=total?cursor:0;s_trace_started=total?flight_started*portTICK_PERIOD_MS:0;
        if(!total)s_trace_wire=0;
        gate = s_spp_gate; link = s_audio_link; session = s_session; offset = s_sample_offset;
        peer_epoch = s_hfp_peer_epoch;
        same_peer = s_hfp_peer_valid && !memcmp(s_peer_bda, s_spp_peer_bda, ESP_BD_ADDR_LEN);
        bytes_in = s_bytes_in; dropped = s_bytes_dropped; zeros = s_zero_samples; callbacks = s_callbacks;
        tx_pcm = s_tx_pcm_bytes; tx_empty = s_tx_empty_fetches; inactive = s_inactive_bytes; max_gap = s_max_callback_gap_us;
        completed = s_spp_completion; completed_len = s_spp_completed_len; completion_ok = s_spp_completion_ok;
        completion_epoch = s_spp_completion_epoch; s_spp_completion = false;
        bool wrong_phone = gate.connected && s_hfp_peer_valid && !same_peer;
        portEXIT_CRITICAL(&s_state_lock);
        if (wrong_phone) {
            ESP_LOGW(TAG, "SPP/HFP peer mismatch: disconnect without forwarding audio");
            esp_spp_disconnect(gate.handle);
            portENTER_CRITICAL(&s_state_lock); audio_spp_close(&s_spp_gate, gate.handle); portEXIT_CRITICAL(&s_state_lock);
            gate.connected = false;
        }
        if (total && (!gate.connected || gate.epoch != packet_epoch)) {
            dsp_stage1_invalidate();
            whisper_transport_invalidate();
            failed += pending_pcm; ++errors; total = cursor = pending_pcm = 0; trace_pending_clear();
        }
        if (total && completed && completion_epoch == packet_epoch) {
            if (!audio_spp_advance(&cursor, total, completed_len, completion_ok)) {
                dsp_stage1_invalidate();
                whisper_transport_invalidate();
                failed += pending_pcm; ++errors; total = cursor = pending_pcm = 0; trace_pending_clear();
                ESP_LOGW(TAG, "SPP failed/invalid partial write: reset stream, never append a new header to a partial frame");
                esp_spp_disconnect(gate.handle);
                portENTER_CRITICAL(&s_state_lock); audio_spp_close(&s_spp_gate, gate.handle); portEXIT_CRITICAL(&s_state_lock);
                gate.connected = false;
            } else {
                audio_spp_watchdog_progress(&watchdog, xTaskGetTickCount()*portTICK_PERIOD_MS);
                if (cursor == total) {
                    if(pending_vad){++vad_packets;vad_wire_bytes+=total;}else sent_wire+=total;
                    if(pending_eos){if(pending_vad)++vad_eos_sent;else ++mel_eos_sent;}
                    if(!pending_vad)sent += pending_pcm;
                    total = cursor = pending_pcm = 0; trace_pending_clear(); last_tx = xTaskGetTickCount();
                }
            }
        }
        audio_spp_timeout_t timeout = total ? audio_spp_watchdog_poll(&watchdog,
            xTaskGetTickCount()*portTICK_PERIOD_MS) : AUDIO_SPP_WAIT;
        if (timeout != AUDIO_SPP_WAIT) {
            portENTER_CRITICAL(&s_state_lock);
            trace_locked(timeout==AUDIO_SPP_WARN?SPP_T_WARN:SPP_T_TIMEOUT,gate.handle,0,0,true,true);
            portEXIT_CRITICAL(&s_state_lock);
        }
        if (timeout == AUDIO_SPP_WARN) ESP_LOGW(TAG,
            "SPP transient pause >=3s: preserve SAME flight cursor=%u/%u, wait for progress; SCO=%u",
            cursor, total, link.state);
        if (timeout == AUDIO_SPP_CLOSE) {
            ESP_LOGW(TAG, "SPP no WRITE progress >=10s: total=%u cursor=%u PCM=%u flight=%d cong=%d SCO=%u; disconnect bounded flight",
                total, cursor, pending_pcm, gate.in_flight, gate.congested, link.state);
            dsp_stage1_invalidate();
            whisper_transport_invalidate();
            failed += pending_pcm; ++errors; total = cursor = pending_pcm = 0; trace_pending_clear();
            esp_spp_disconnect(gate.handle);
            portENTER_CRITICAL(&s_state_lock); audio_spp_close(&s_spp_gate, gate.handle); portEXIT_CRITICAL(&s_state_lock);
            gate.connected = false;
        }
        if (!total && whisper_mode()) {
            if(!whisper_transport_enabled()) {ulTaskNotifyTake(pdTRUE,pdMS_TO_TICKS(10));continue;}
            mel_block_t block;
            vad_block_t vad;
            bool shadow=false, received=false;
            /* Fair only between COMPLETE packets: two MEL then one shadow.
             * No second flight and no prefetched packet survives invalidation. */
            if(mel_burst>=2)shadow=vad_shadow_receive(&vad);
            if(!shadow)received=whisper_transport_receive(&block,0);
            if(!received&&!shadow)shadow=vad_shadow_receive(&vad);
            if(shadow){
                if(vad.flags==VAD_FLAG_EOS)++vad_eos_received;
                if(!gate.connected||!same_peer||vad.peer_epoch!=peer_epoch){
                    if(vad.flags==VAD_FLAG_EOS)++vad_eos_offline;
                    shadow=false; /* discarded wire block is a gap, not a source reset */
                }else{
                    total=vad_packet(packet,sizeof(packet),&vad,s_boot_id);cursor=0;
                    pending_pcm=0;pending_vad=true;pending_requires_peer=true;pending_eos=vad.flags==VAD_FLAG_EOS;
                    packet_epoch=gate.epoch;packet_peer_epoch=vad.peer_epoch;mel_burst=0;
                    flight_started=xTaskGetTickCount();
                    audio_spp_watchdog_progress(&watchdog,flight_started*portTICK_PERIOD_MS);
                }
            }
            if(received&&block.flags==MEL_FLAG_EOS)++mel_eos_received;
            if(received&&(!gate.connected||!same_peer||block.peer_epoch!=peer_epoch)) {
                if(block.flags==MEL_FLAG_EOS)++mel_eos_offline;
                offline+=block.frames*80*2; received=false; /* keep the independent source frontend continuous */
            }
            bool heartbeat=!received&&!shadow&&gate.connected&&xTaskGetTickCount()-last_tx>=pdMS_TO_TICKS(1000);
            if(heartbeat) block=(mel_block_t){.session=session,.peer_epoch=peer_epoch,.offset=offset,.flags=MEL_FLAG_HEARTBEAT,.codec=1};
            if(received||heartbeat) {
                total=mel_packet(packet,sizeof(packet),&block,s_boot_id);cursor=0;
                pending_pcm=block.frames*80*2;pending_vad=false;pending_eos=block.flags==MEL_FLAG_EOS;
                pending_requires_peer=block.flags!=MEL_FLAG_HEARTBEAT;
                packet_epoch=gate.epoch;packet_peer_epoch=block.peer_epoch;flight_started=xTaskGetTickCount();
                if(received&&mel_burst<2)++mel_burst;
                audio_spp_watchdog_progress(&watchdog,flight_started*portTICK_PERIOD_MS);
            }
            if(!total)ulTaskNotifyTake(pdTRUE,pdMS_TO_TICKS(10));
        } else if (!total) {
            audio_frame_t frame;
            bool received = xQueueReceive(s_audio_queue, &frame, pdMS_TO_TICKS(10)) == pdTRUE;
            if (received && !frame.flags) {
                TickType_t started = xTaskGetTickCount();
                audio_frame_t next;
                while (frame.length < AUDIO_FRAME_BYTES) {
                    TickType_t elapsed = xTaskGetTickCount() - started;
                    if (elapsed >= pdMS_TO_TICKS(30) || xQueuePeek(s_audio_queue, &next, pdMS_TO_TICKS(30) - elapsed) != pdTRUE) break;
                    if (!audio_frame_append(&frame, &next)) break;
                    xQueueReceive(s_audio_queue, &next, 0);
                }
            }
            if (received && (!gate.connected || !same_peer || frame.peer_epoch != peer_epoch)) {
                dsp_stage1_invalidate();
                offline += frame.length; received = false;
            }
            bool heartbeat = !received && gate.connected && xTaskGetTickCount() - last_tx >= pdMS_TO_TICKS(1000);
            if (received || heartbeat) {
                if (received) dsp_stage1_submit(&frame); /* once at wire-frame formation, not on partial retry */
                if (heartbeat) frame = (audio_frame_t){.session=session, .sample_offset=offset, .flags=AUDIO_FLAG_HEARTBEAT};
                memcpy(packet, "PCM1", 4); put32(packet + 4, s_boot_id); put32(packet + 8, frame.session);
                put32(packet + 12, frame.sample_offset); put16(packet + 16, 8000); put16(packet + 18, frame.length);
                put32(packet + 20, frame.flags); memcpy(packet + HEADER_BYTES, frame.pcm, frame.length);
                total = HEADER_BYTES + frame.length; cursor = 0; pending_pcm = frame.length;
                pending_requires_peer=frame.length!=0;
                packet_epoch = gate.epoch; packet_peer_epoch = peer_epoch; flight_started = xTaskGetTickCount();
                audio_spp_watchdog_progress(&watchdog, flight_started*portTICK_PERIOD_MS);
            }
        }
        if (total) {
            portENTER_CRITICAL(&s_state_lock);
            bool peer_safe = !pending_requires_peer || (s_hfp_peer_valid && s_hfp_peer_epoch == packet_peer_epoch &&
                !memcmp(s_peer_bda, s_spp_peer_bda, ESP_BD_ADDR_LEN));
            bool start = peer_safe && s_spp_gate.epoch == packet_epoch && audio_spp_begin(&s_spp_gate, pending_pcm);
            uint32_t handle = s_spp_gate.handle;
            if(start) {
                ++s_trace_seq;s_trace_total=total;s_trace_cursor=cursor;
                s_trace_started=flight_started*portTICK_PERIOD_MS;
                s_trace_wire=pending_vad?2:(whisper_mode()?1:0);
                trace_locked(SPP_T_SUBMIT,handle,0,total-cursor,true,false);
            }
            portEXIT_CRITICAL(&s_state_lock);
            if (!peer_safe) {
                dsp_stage1_invalidate();
                whisper_transport_invalidate();
                failed += pending_pcm; ++errors; total = cursor = pending_pcm = 0; trace_pending_clear();
                // A partial wire frame cannot be followed by another frame on this stream.
                esp_spp_disconnect(handle);
                portENTER_CRITICAL(&s_state_lock); audio_spp_close(&s_spp_gate, handle); portEXIT_CRITICAL(&s_state_lock);
            }
            if (start) {
                esp_err_t result = esp_spp_write(handle, total - cursor, packet + cursor);
                portENTER_CRITICAL(&s_state_lock);
                trace_locked(SPP_T_RESULT,handle,result,total-cursor,result==ESP_OK,result!=ESP_OK);
                portEXIT_CRITICAL(&s_state_lock);
                if (result != ESP_OK) {
                    portENTER_CRITICAL(&s_state_lock);
                    if (s_spp_gate.epoch == packet_epoch) audio_spp_close(&s_spp_gate, handle);
                    portEXIT_CRITICAL(&s_state_lock);
                    esp_spp_disconnect(handle);
                    ESP_LOGW(TAG, "SPP enqueue failed: %s", esp_err_to_name(result));
                }
            }
        }
        if (xTaskGetTickCount() - last_log >= pdMS_TO_TICKS(5000)) {
            ESP_LOGI(TAG, "SPP in=%lu dropped=%lu offline=%lu completed=%lu failed=%lu errors=%lu queue=%u heap=%lu connected=%d congested=%d flight=%d",
                (unsigned long)bytes_in, (unsigned long)dropped, (unsigned long)offline, (unsigned long)sent,
                (unsigned long)failed, (unsigned long)errors, (unsigned)uxQueueMessagesWaiting(s_audio_queue),
                (unsigned long)esp_get_free_heap_size(), gate.connected, gate.congested, gate.in_flight);
            ESP_LOGI(TAG, "SPP pending wire=%u cursor=%u PCM=%u age_ms=%lu", total, cursor, pending_pcm,
                total ? (unsigned long)((xTaskGetTickCount()-flight_started)*portTICK_PERIOD_MS) : 0);
            if(whisper_mode())ESP_LOGI(TAG,"EOS MEL received=%lu sent=%lu offline=%lu; VAD received=%lu sent=%lu offline=%lu",
                (unsigned long)mel_eos_received,(unsigned long)mel_eos_sent,(unsigned long)mel_eos_offline,
                (unsigned long)vad_eos_received,(unsigned long)vad_eos_sent,(unsigned long)vad_eos_offline);
            if(whisper_mode())ESP_LOGI(TAG,"VAD1 shadow_packets=%lu wire_bytes=%lu; gaps=UNKNOWN, MEL1 source unchanged",
                (unsigned long)vad_packets,(unsigned long)vad_wire_bytes);
            if(whisper_mode())ESP_LOGI(TAG,"MEL1 wire_completed=%lu frames_completed=%lu; completed is source-equivalent bytes, NOT received PCM waveform",
                (unsigned long)sent_wire,(unsigned long)(sent/160));
            ESP_LOGI(TAG, "BT PCM callbacks=%lu zero_samples=%lu max_gap_us=%lu SCO=%u session=%lu inactive=%lu tx_pcm=%lu tx_empty=%lu",
                (unsigned long)callbacks, (unsigned long)zeros, (unsigned long)max_gap, link.state,
                (unsigned long)session, (unsigned long)inactive, (unsigned long)tx_pcm, (unsigned long)tx_empty);
            if (audio_link_active(&link)) {
                portENTER_CRITICAL(&s_state_lock); s_stats_request_session = session; s_stats_request_handle = link.handle; portEXIT_CRITICAL(&s_state_lock);
                esp_hf_client_pkt_stat_nums_get(link.handle);
            } else {
                portENTER_CRITICAL(&s_state_lock);
                struct hf_client_pkt_status_nums retained = s_last_sco_stats;
                bool valid = s_last_sco_valid; uint32_t retained_session = s_last_sco_session;
                portEXIT_CRITICAL(&s_state_lock);
                if (valid) ESP_LOGI(TAG, "SCO last session=%lu rx=%lu correct=%lu err=%lu none=%lu lost=%lu tx=%lu discarded=%lu",
                    (unsigned long)retained_session, (unsigned long)retained.rx_total, (unsigned long)retained.rx_correct,
                    (unsigned long)retained.rx_err, (unsigned long)retained.rx_none, (unsigned long)retained.rx_lost,
                    (unsigned long)retained.tx_total, (unsigned long)retained.tx_discarded);
            }
            last_log = xTaskGetTickCount();
        }
        portENTER_CRITICAL(&s_state_lock);
        bool completion_ready = s_spp_completion;
        portEXIT_CRITICAL(&s_state_lock);
        uint32_t wait_ms = audio_spp_owner_wait_ms(total, completion_ready);
        if (wait_ms) {
            TickType_t wait_ticks = pdMS_TO_TICKS(wait_ms);
            ulTaskNotifyTake(pdTRUE, wait_ticks ? wait_ticks : 1);
        }
        /* With no pending wire, loop directly to xQueueReceive: it blocks
         * when idle, or drains backlog without an unconditional tick delay. */
    }
}

/* ================= 3. Bluetooth HFP ================= */

/* Audio entrante del telefono (contexto de tarea BT: debe ser rapido y no bloquear) */
static void hf_incoming_audio_cb(const uint8_t *buf, uint32_t len)
{
    /* IDF owns buf only during this callback. Copy PCM before returning. */
    if (!buf || !len || (len & 1)) return;
    uint32_t zeros = 0;
    for (uint32_t i = 0; i < len; i += 2) if (buf[i] == 0 && buf[i+1] == 0) ++zeros;
    int64_t now = esp_timer_get_time();
    audio_frame_t frame;
    portENTER_CRITICAL(&s_state_lock);
    s_bytes_in += len;
    s_zero_samples += zeros; ++s_callbacks;
    if (s_last_callback_us && now - s_last_callback_us > s_max_callback_gap_us)
        s_max_callback_gap_us = now - s_last_callback_us;
    s_last_callback_us = now;
    bool active = s_audio_active;
    frame.session = s_session;
    frame.peer_epoch = s_hfp_peer_epoch; frame.flags = 0;
    frame.sample_offset = s_sample_offset;
    if (active) s_silence_credit = audio_credit_add(s_silence_credit, len);
    if (!active) s_inactive_bytes += len;
    if (active) s_sample_offset += len / 2; /* advance even when overloaded */
    portEXIT_CRITICAL(&s_state_lock);
    if (!active) return;
    esp_hf_client_outgoing_data_ready(); /* RX-paced, finite TX credit */
    for (uint32_t offset = 0; offset < len; ) {
        frame.length = (len - offset > AUDIO_FRAME_BYTES) ? AUDIO_FRAME_BYTES : len - offset;
        memcpy(frame.pcm, buf + offset, frame.length);
        if (xQueueSend(s_audio_queue, &frame, 0) != pdTRUE) {
            portENTER_CRITICAL(&s_state_lock);
            s_bytes_dropped += frame.length;
            portEXIT_CRITICAL(&s_state_lock);
        }
        offset += frame.length;
        frame.sample_offset += frame.length / 2;
    }
}

/* Audio saliente (hacia el telefono): se envia silencio.
 * Es necesario para que el enlace SCO por HCI funcione correctamente. */
static uint32_t hf_outgoing_audio_cb(uint8_t *p_buf, uint32_t sz)
{
    /* IDF drains this callback in a while(true) loop. Always returning sz
     * makes an infinite source and floods the controller/BT work queue. */
    portENTER_CRITICAL(&s_state_lock);
    bool available = audio_credit_take(&s_silence_credit, s_audio_active, sz);
    if (available) s_tx_pcm_bytes += sz; else ++s_tx_empty_fetches;
    portEXIT_CRITICAL(&s_state_lock);
    if (!available) return 0;
    memset(p_buf, 0, sz);
    return sz;
}

/* Eventos del perfil manos libres */
static void hf_event_cb(esp_hf_client_cb_event_t event, esp_hf_client_cb_param_t *param)
{
    switch (event) {
    case ESP_HF_CLIENT_CONNECTION_STATE_EVT:
        ESP_LOGI(TAG, "HFP conexion: estado %d", param->conn_stat.state);
        if (param->conn_stat.state == ESP_HF_CLIENT_CONNECTION_STATE_CONNECTED ||
            param->conn_stat.state == ESP_HF_CLIENT_CONNECTION_STATE_SLC_CONNECTED) {
            portENTER_CRITICAL(&s_state_lock);
            if (!s_hfp_peer_valid || memcmp(s_peer_bda, param->conn_stat.remote_bda, ESP_BD_ADDR_LEN)) ++s_hfp_peer_epoch;
            memcpy(s_peer_bda, param->conn_stat.remote_bda, ESP_BD_ADDR_LEN); s_hfp_peer_valid = true;
            portEXIT_CRITICAL(&s_state_lock);
        }
        if (param->conn_stat.state == ESP_HF_CLIENT_CONNECTION_STATE_DISCONNECTED) {
            audio_frame_t end={0};
            portENTER_CRITICAL(&s_state_lock);
            bool ended=audio_end_transition(&s_audio_active,false,s_session,s_hfp_peer_epoch,s_sample_offset,&end);
            s_hfp_peer_valid = false; ++s_hfp_peer_epoch;
            audio_link_event(&s_audio_link, 0, 0);
            s_silence_credit = 0;
            portEXIT_CRITICAL(&s_state_lock);
            if(ended)queue_source_end(&end,"HFP_DISCONNECTED");
        }
        break;

    case ESP_HF_CLIENT_AUDIO_STATE_EVT:
        ESP_LOGI(TAG, "HFP SCO reported=%d handle=%u format=%s", param->audio_stat.state,
                 (param->audio_stat.state == ESP_HF_CLIENT_AUDIO_STATE_CONNECTED ||
                  param->audio_stat.state == ESP_HF_CLIENT_AUDIO_STATE_CONNECTED_MSBC) ? param->audio_stat.sync_conn_handle : 0,
                 param->audio_stat.state == ESP_HF_CLIENT_AUDIO_STATE_CONNECTED ? "CVSD PCM16 mono 8000" : "not-CVSD");
        portENTER_CRITICAL(&s_state_lock);
        bool new_link = audio_link_event(&s_audio_link, param->audio_stat.state, param->audio_stat.sync_conn_handle);
        bool next_active=audio_link_active(&s_audio_link);
        if (new_link) {
            ++s_session; s_sample_offset = 0;
            s_last_callback_us = 0; s_max_callback_gap_us = 0; s_silence_credit = 0;
        } else if (!next_active) s_silence_credit = 0;
        audio_frame_t end={0};
        bool ended=audio_end_transition(&s_audio_active,next_active,s_session,s_hfp_peer_epoch,s_sample_offset,&end);
        portEXIT_CRITICAL(&s_state_lock);
        if(ended)queue_source_end(&end,"SCO_DISCONNECTED");
        break;

    case ESP_HF_CLIENT_CIND_CALL_EVT: {
        ESP_LOGI(TAG, "Indicador de llamada: %d", param->call.status);
        portENTER_CRITICAL(&s_state_lock);
        s_call_phase = param->call.status;
        bool request = param->call.status == ESP_HF_CALL_STATUS_CALL_IN_PROGRESS && audio_link_request(&s_audio_link);
        portEXIT_CRITICAL(&s_state_lock);
        if (request) {
            esp_err_t result = esp_hf_client_connect_audio(s_peer_bda);
            ESP_LOGI(TAG, "Audio request result=%s", esp_err_to_name(result));
            if (result != ESP_OK) {
                portENTER_CRITICAL(&s_state_lock);
                if (s_audio_link.state == 1) audio_link_event(&s_audio_link, 0, 0);
                portEXIT_CRITICAL(&s_state_lock);
            }
        } else ESP_LOGI(TAG, "No redundant SCO request");
        break;
    }
    case ESP_HF_CLIENT_CIND_CALL_SETUP_EVT:
        portENTER_CRITICAL(&s_state_lock); s_call_setup = param->call_setup.status; portEXIT_CRITICAL(&s_state_lock);
        ESP_LOGI(TAG, "Call setup=%d", param->call_setup.status);
        break;
    case ESP_HF_CLIENT_CIND_CALL_HELD_EVT:
        portENTER_CRITICAL(&s_state_lock); s_call_held = param->call_held.status; portEXIT_CRITICAL(&s_state_lock);
        ESP_LOGI(TAG, "Call held=%d", param->call_held.status);
        break;
    case ESP_HF_CLIENT_PKT_STAT_NUMS_GET_EVT:
        portENTER_CRITICAL(&s_state_lock);
        uint32_t stats_session = s_stats_request_session;
        uint16_t stats_handle = s_stats_request_handle;
        s_last_sco_stats = param->pkt_nums;
        s_last_sco_session = stats_session; s_last_sco_handle = stats_handle;
        s_last_sco_valid = true;
        portEXIT_CRITICAL(&s_state_lock);
        ESP_LOGI(TAG, "SCO stats session=%lu handle=%u rx=%lu correct=%lu err=%lu none=%lu lost=%lu tx=%lu discarded=%lu",
                 (unsigned long)stats_session, stats_handle, (unsigned long)param->pkt_nums.rx_total,
                 (unsigned long)param->pkt_nums.rx_correct, (unsigned long)param->pkt_nums.rx_err,
                 (unsigned long)param->pkt_nums.rx_none, (unsigned long)param->pkt_nums.rx_lost,
                 (unsigned long)param->pkt_nums.tx_total, (unsigned long)param->pkt_nums.tx_discarded);
        break;

    default:
        break;
    }
}

/* Eventos GAP: emparejamiento */
static void gap_cb(esp_bt_gap_cb_event_t event, esp_bt_gap_cb_param_t *param)
{
    switch (event) {
    case ESP_BT_GAP_AUTH_CMPL_EVT:
        if (param->auth_cmpl.stat == ESP_BT_STATUS_SUCCESS) {
            ESP_LOGI(TAG, "Emparejado con: %s", param->auth_cmpl.device_name);
            /* Guardar la direccion y pedir la conexion del perfil manos libres */
            memcpy(s_peer_bda, param->auth_cmpl.bda, ESP_BD_ADDR_LEN);
            esp_hf_client_connect(param->auth_cmpl.bda);
        } else {
            ESP_LOGE(TAG, "Fallo de emparejamiento: %d", param->auth_cmpl.stat);
        }
        break;

    case ESP_BT_GAP_CFM_REQ_EVT:
        /* SSP: aceptar la comparacion numerica automaticamente */
        ESP_LOGI(TAG, "Confirmar codigo: %lu", (unsigned long)param->cfm_req.num_val);
        esp_bt_gap_ssp_confirm_reply(param->cfm_req.bda, true);
        break;

    case ESP_BT_GAP_PIN_REQ_EVT: {
        /* Dispositivos legacy: PIN 0000 */
        esp_bt_pin_code_t pin = {'0', '0', '0', '0'};
        esp_bt_gap_pin_reply(param->pin_req.bda, true, 4, pin);
        break;
    }

    default:
        break;
    }
}

static void bt_init(void)
{
    /* Liberar la memoria de BLE (no se usa): ahorra bastante RAM en el ESP32 */
    ESP_ERROR_CHECK(esp_bt_controller_mem_release(ESP_BT_MODE_BLE));

    esp_bt_controller_config_t bt_cfg = BT_CONTROLLER_INIT_CONFIG_DEFAULT();
    ESP_ERROR_CHECK(esp_bt_controller_init(&bt_cfg));
    ESP_ERROR_CHECK(esp_bt_controller_enable(ESP_BT_MODE_CLASSIC_BT));
    ESP_ERROR_CHECK(esp_bluedroid_init());
    ESP_ERROR_CHECK(esp_bluedroid_enable());

    esp_bt_gap_set_device_name(BT_DEVICE_NAME);
    ESP_ERROR_CHECK(esp_bt_gap_register_callback(gap_cb));

    /* Emparejamiento simple (SSP) */
    esp_bt_sp_param_t param_type = ESP_BT_SP_IOCAP_MODE;
    esp_bt_io_cap_t iocap = ESP_BT_IO_CAP_IO;
    esp_bt_gap_set_security_param(param_type, &iocap, sizeof(uint8_t));

    /* Cliente HFP: registrar callbacks ANTES de init */
    ESP_ERROR_CHECK(esp_hf_client_register_callback(hf_event_cb));
    ESP_ERROR_CHECK(esp_hf_client_register_data_callback(hf_incoming_audio_cb,
                                                         hf_outgoing_audio_cb));
    ESP_ERROR_CHECK(esp_hf_client_init());

    if (spp_transport_enabled()) {
        ESP_ERROR_CHECK(esp_spp_register_callback(spp_event_cb));
        esp_spp_cfg_t spp_cfg = {.mode=ESP_SPP_MODE_CB, .enable_l2cap_ertm=false, .tx_buffer_size=0};
        ESP_ERROR_CHECK(esp_spp_enhanced_init(&spp_cfg));
        ESP_LOGI(TAG, "SPP RFCOMM global L2CAP mode=BASIC (ERTM disabled), controlled shared-HFP channel trial");
    }

    /* Visible y conectable para que el celular pueda emparejarse */
    ESP_ERROR_CHECK(esp_bt_gap_set_scan_mode(ESP_BT_CONNECTABLE, ESP_BT_GENERAL_DISCOVERABLE));
    ESP_LOGI(TAG, "Bluetooth listo. Visible como '%s'", BT_DEVICE_NAME);
}

/* ================= 4. Main ================= */
void app_main(void)
{
    /* NVS: necesario para Wi-Fi y Bluetooth */
    esp_err_t ret = nvs_flash_init();
    if (ret == ESP_ERR_NVS_NO_FREE_PAGES || ret == ESP_ERR_NVS_NEW_VERSION_FOUND) {
        ESP_ERROR_CHECK(nvs_flash_erase());
        ESP_ERROR_CHECK(nvs_flash_init());
    }

    s_boot_id = esp_random();
    s_audio_queue = xQueueCreate(AUDIO_QUEUE_FRAMES, sizeof(audio_frame_t));
    if (!s_audio_queue) { ESP_LOGE(TAG, "Sin memoria para audio"); return; }
    if(!whisper_mode())dsp_stage1_start(); /* distinct legacy diagnostic contract */
    /* Start consumer before callbacks can produce audio. */
    if (xTaskCreatePinnedToCore(spp_transport_enabled() ? spp_stream_task : udp_stream_task, "audio_core1", whisper_mode()?6144:4096, NULL, 5, &s_audio_owner, 1) != pdPASS) {
        ESP_LOGE(TAG, "No se pudo iniciar audio core 1"); return;
    }
    if(whisper_mode()&&!whisper_transport_start(s_audio_queue,s_audio_owner,s_boot_id)) {
        ESP_LOGE(TAG,"MEL1 initialization failed: BT link remains available, no mislabeled PCM fallback");
    }

    /* Bluetooth primero (necesita bloque grande de RAM contigua), luego Wi-Fi */
    /* Static metadata storage needs no heap and captures early BT events.
     * Allocate the UART task only AFTER Bluetooth's large contiguous blocks. */
    portENTER_CRITICAL(&s_state_lock);s_trace_enabled=spp_transport_enabled();portEXIT_CRITICAL(&s_state_lock);
    bt_init();
    if(spp_transport_enabled() && xTaskCreatePinnedToCore(spp_trace_task,"spp_trace",3072,NULL,1,NULL,1)!=pdPASS) {
        portENTER_CRITICAL(&s_state_lock);s_trace_enabled=false;portEXIT_CRITICAL(&s_state_lock);
        ESP_LOGW(TAG,"SPP_TRACE disabled: task allocation failed; transport unchanged; early metadata not emitted");
    }
#ifdef CONFIG_AUDIO_DIAGNOSTIC_BT_ONLY
    const bool bt_only = true;
#else
    const bool bt_only = false;
#endif
    if (bt_only) {
        ESP_LOGW(TAG, "DIAGNOSTIC BT ONLY: Wi-Fi NOT initialized; no app audio recording. Restore normal firmware after test.");
    } else if (spp_transport_enabled()) {
        ESP_LOGI(TAG, "NORMAL SPP: Wi-Fi NOT initialized; paired phone receives %s over RFCOMM",whisper_mode()?"MEL1 features":"PCM1");
    } else wifi_init();

    /* Bluetooth core 0; Wi-Fi and the copied PCM owner core 1. */


    ESP_LOGI(TAG, "Listo. Empareja el celular con '%s' y haz una llamada.", BT_DEVICE_NAME);
}
