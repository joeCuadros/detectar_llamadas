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
#include "freertos/ringbuf.h"
#include "freertos/event_groups.h"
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
#define WIFI_SSID            "Xd123"
#define WIFI_PASS            "1234567890"
#define UDP_PORT             5005

/* Dejar "" para usar automaticamente la IP del celular (gateway del hotspot).
 * Si quieres enviar a otra IP (por ejemplo tu PC), pon "192.168.43.50" */
#define UDP_TARGET_OVERRIDE  ""

#define BT_DEVICE_NAME       "ESP32"

#define RINGBUF_SIZE         8192   /* 8 KB = aprox. 0.5 s de audio a 8 kHz / 16 bit */
#define UDP_PKT_BYTES        480    /* 240 muestras = 30 ms a 8 kHz */
#define UDP_FLUSH_MS         30     /* si no se llena el paquete, se envia igual */

#define GOT_IP_BIT           BIT0   /* bit del event group: Wi-Fi con IP lista */

static const char *TAG = "AUDIO_STREAM";

static RingbufHandle_t     s_audio_ringbuf = NULL;   /* buffer entre BT y UDP */
static EventGroupHandle_t  s_evt = NULL;             /* avisa cuando hay IP */
static struct sockaddr_in  s_dest_addr;              /* destino UDP (celular) */
static esp_bd_addr_t       s_peer_bda;               /* direccion BT del celular */

/* Estadisticas */
static volatile uint32_t s_bytes_in = 0;        /* bytes recibidos por Bluetooth */
static volatile uint32_t s_bytes_dropped = 0;   /* bytes perdidos por buffer lleno */

/* ================= 1. Wi-Fi ================= */
static void wifi_event_handler(void *arg, esp_event_base_t base, int32_t id, void *data)
{
    if (base == WIFI_EVENT && id == WIFI_EVENT_STA_START) {
        /* Wi-Fi iniciado: conectar al hotspot */
        esp_wifi_connect();
    } else if (base == WIFI_EVENT && id == WIFI_EVENT_STA_DISCONNECTED) {
        /* Se perdio la conexion: limpiar bit y reintentar */
        xEventGroupClearBits(s_evt, GOT_IP_BIT);
        ESP_LOGW(TAG, "Wi-Fi desconectado, reconectando...");
        esp_wifi_connect();
    } else if (base == IP_EVENT && id == IP_EVENT_STA_GOT_IP) {
        ip_event_got_ip_t *ev = (ip_event_got_ip_t *)data;

        if (strlen(UDP_TARGET_OVERRIDE) > 0) {
            /* Destino fijo definido por el usuario */
            s_dest_addr.sin_addr.s_addr = inet_addr(UDP_TARGET_OVERRIDE);
        } else {
            /* El celular es el router: su IP es el gateway */
            s_dest_addr.sin_addr.s_addr = ev->ip_info.gw.addr;
        }

        char ip_str[16];
        snprintf(ip_str, sizeof(ip_str), IPSTR, IP2STR(&ev->ip_info.gw));
        ESP_LOGI(TAG, "Wi-Fi OK. Gateway (celular): %s -> UDP puerto %d", ip_str, UDP_PORT);

        /* Avisar a la tarea UDP que ya puede enviar */
        xEventGroupSetBits(s_evt, GOT_IP_BIT);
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

    /* Mejor convivencia Wi-Fi/Bluetooth en la radio compartida del ESP32 */
    ESP_ERROR_CHECK(esp_wifi_set_ps(WIFI_PS_MIN_MODEM));
    ESP_ERROR_CHECK(esp_wifi_set_bandwidth(WIFI_IF_STA, WIFI_BW_HT20));
}

/* ================= 2. Tarea UDP ================= */
static void udp_stream_task(void *arg)
{
    /* Esperar hasta tener IP */
    xEventGroupWaitBits(s_evt, GOT_IP_BIT, pdFALSE, pdTRUE, portMAX_DELAY);

    int sock = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    if (sock < 0) {
        ESP_LOGE(TAG, "No se pudo crear el socket UDP (errno %d)", errno);
        vTaskDelete(NULL);
        return;
    }
    s_dest_addr.sin_family = AF_INET;
    s_dest_addr.sin_port   = htons(UDP_PORT);
    ESP_LOGI(TAG, "Socket UDP listo");

    static uint8_t pkt[UDP_PKT_BYTES];
    size_t fill = 0;
    TickType_t last_log = xTaskGetTickCount();
    uint32_t sent_bytes = 0, send_errs = 0;

    while (1) {
        size_t got = 0;
        /* Lee lo que haya (hasta completar el paquete); espera max. UDP_FLUSH_MS */
        uint8_t *d = (uint8_t *)xRingbufferReceiveUpTo(s_audio_ringbuf, &got,
                                pdMS_TO_TICKS(UDP_FLUSH_MS), UDP_PKT_BYTES - fill);
        if (d) {
            memcpy(pkt + fill, d, got);
            fill += got;
            vRingbufferReturnItem(s_audio_ringbuf, d);
        }

        /* Enviar paquete completo, o parcial si hubo timeout */
        if (fill >= UDP_PKT_BYTES || (fill > 0 && d == NULL)) {
            int r = sendto(sock, pkt, fill, 0,
                           (struct sockaddr *)&s_dest_addr, sizeof(s_dest_addr));
            if (r < 0) send_errs++; else sent_bytes += r;
            fill = 0;
        }

        /* Estadisticas cada 5 segundos */
        if ((xTaskGetTickCount() - last_log) >= pdMS_TO_TICKS(5000)) {
            ESP_LOGI(TAG, "in=%lu B, dropped=%lu B, sent=%lu B, send_err=%lu, heap=%lu",
                     (unsigned long)s_bytes_in, (unsigned long)s_bytes_dropped,
                     (unsigned long)sent_bytes, (unsigned long)send_errs,
                     (unsigned long)esp_get_free_heap_size());
            last_log = xTaskGetTickCount();
        }
    }
}

/* ================= 3. Bluetooth HFP ================= */

/* Audio entrante del telefono (contexto de tarea BT: debe ser rapido y no bloquear) */
static void hf_incoming_audio_cb(const uint8_t *buf, uint32_t len)
{
    s_bytes_in += len;
    if (xRingbufferSend(s_audio_ringbuf, buf, len, 0) != pdTRUE) {
        s_bytes_dropped += len;   /* buffer lleno: se descarta */
    }
}

/* Audio saliente (hacia el telefono): se envia silencio.
 * Es necesario para que el enlace SCO por HCI funcione correctamente. */
static uint32_t hf_outgoing_audio_cb(uint8_t *p_buf, uint32_t sz)
{
    memset(p_buf, 0, sz);
    esp_hf_client_outgoing_data_ready();
    return sz;
}

/* Eventos del perfil manos libres */
static void hf_event_cb(esp_hf_client_cb_event_t event, esp_hf_client_cb_param_t *param)
{
    switch (event) {
    case ESP_HF_CLIENT_CONNECTION_STATE_EVT:
        /* 0=desconectado 1=conectando 2=conectado 3=SLC listo 4=desconectando */
        ESP_LOGI(TAG, "HFP conexion: estado %d", param->conn_stat.state);
        if (param->conn_stat.state == ESP_HF_CLIENT_CONNECTION_STATE_CONNECTED ||
            param->conn_stat.state == ESP_HF_CLIENT_CONNECTION_STATE_SLC_CONNECTED) {
            /* Guardar direccion del celular para pedir el audio despues */
            memcpy(s_peer_bda, param->conn_stat.remote_bda, ESP_BD_ADDR_LEN);
        }
        break;

    case ESP_HF_CLIENT_AUDIO_STATE_EVT:
        /* 0=desconectado 1=conectando 2=conectado (CVSD) 3=conectado (mSBC) */
        ESP_LOGI(TAG, "HFP audio (SCO): estado %d", param->audio_stat.state);
        break;

    case ESP_HF_CLIENT_CIND_CALL_EVT:
        ESP_LOGI(TAG, "Indicador de llamada: %d", param->call.status);
        /* Al iniciar una llamada, pedir el canal de audio */
        if (param->call.status == ESP_HF_CALL_STATUS_CALL_IN_PROGRESS) {
            esp_hf_client_connect_audio(s_peer_bda);
        }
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

    s_evt = xEventGroupCreate();
    /* BYTEBUF: flujo continuo de bytes, permite leer bloques del tamano que queramos */
    s_audio_ringbuf = xRingbufferCreate(RINGBUF_SIZE, RINGBUF_TYPE_BYTEBUF);
    if (!s_evt || !s_audio_ringbuf) {
        ESP_LOGE(TAG, "Sin memoria para buffers");
        return;
    }

    /* Bluetooth primero (necesita bloque grande de RAM contigua), luego Wi-Fi */
    bt_init();
    wifi_init();

    /* Wi-Fi y BT corren en el Core 0; la tarea UDP va al Core 1 */
    xTaskCreatePinnedToCore(udp_stream_task, "udp_task", 4096, NULL, 5, NULL, 1);

    ESP_LOGI(TAG, "Listo. Empareja el celular con '%s' y haz una llamada.", BT_DEVICE_NAME);
}