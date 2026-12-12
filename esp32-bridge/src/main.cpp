// PhoneKeys Bridge – firmware cho ESP32 (NimBLE-Arduino 2.x)
//
// ESP32 cùng lúc:
//  1. Là thiết bị BLE HID tổng hợp: bàn phím + chuột + phím media + tay cầm
//     → iPad / Android TV ghép đôi như thiết bị thật.
//  2. Mở một dịch vụ BLE riêng → app PhoneKeys trên iPhone ghi report vào đây,
//     ESP32 chuyển sang đúng loại thiết bị.
//
// Gói iPhone gửi: [report_id, payload…]
//   1 bàn phím  (8 byte): modifier, 0, k1..k6
//   2 chuột     (7 byte): nút, X lo, X hi, Y lo, Y hi, cuộn dọc, cuộn ngang
//   3 media     (2 byte): mã consumer 16-bit (little endian), 0 = nhả
//   4 tay cầm   (7 byte): nút lo, nút hi, hat (8 = giữa), LX, LY, RX, RY
// Gói 8 byte không có id (app iOS bản cũ) = report bàn phím.

#include <Arduino.h>
#include <NimBLEDevice.h>
#include <NimBLEHIDDevice.h>

static const char* DEVICE_NAME = "PhoneKeys Bridge";

// Phải trùng với app iOS (BLEBridge.swift)
#define BRIDGE_SERVICE_UUID "7f1e0001-5b6a-4c1e-9d3a-6b1f2c3d4e5f"
#define BRIDGE_REPORT_UUID  "7f1e0002-5b6a-4c1e-9d3a-6b1f2c3d4e5f"   // iPhone ghi report
#define BRIDGE_STATUS_UUID  "7f1e0003-5b6a-4c1e-9d3a-6b1f2c3d4e5f"   // báo iPhone: TV/iPad đã nối chưa

#ifndef LED_BUILTIN
#define LED_BUILTIN 2
#endif

enum { ID_KEYBOARD = 1, ID_MOUSE = 2, ID_CONSUMER = 3, ID_GAMEPAD = 4 };
static const uint8_t REPORT_LEN[5] = {0, 8, 7, 2, 7};

// Giống hệt descriptor của app Android (Hid.kt)
static const uint8_t REPORT_MAP[] = {
  // Bàn phím
  0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, ID_KEYBOARD,
  0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
  0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
  0x95, 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x91, 0x02,
  0x95, 0x01, 0x75, 0x03, 0x91, 0x01,
  0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x73, 0x05, 0x07, 0x19, 0x00, 0x29, 0x73, 0x81, 0x00,
  0xC0,
  // Chuột
  0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x85, ID_MOUSE,
  0x09, 0x01, 0xA1, 0x00,
  0x05, 0x09, 0x19, 0x01, 0x29, 0x05, 0x15, 0x00, 0x25, 0x01, 0x95, 0x05, 0x75, 0x01, 0x81, 0x02,
  0x95, 0x01, 0x75, 0x03, 0x81, 0x01,
  0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x16, 0x01, 0x80, 0x26, 0xFF, 0x7F, 0x75, 0x10, 0x95, 0x02, 0x81, 0x06,
  0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x01, 0x81, 0x06,
  0x05, 0x0C, 0x0A, 0x38, 0x02, 0x95, 0x01, 0x81, 0x06,
  0xC0, 0xC0,
  // Phím media / hệ thống
  0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, ID_CONSUMER,
  0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03, 0x75, 0x10, 0x95, 0x01, 0x81, 0x00,
  0xC0,
  // Tay cầm
  0x05, 0x01, 0x09, 0x05, 0xA1, 0x01, 0x85, ID_GAMEPAD,
  0x05, 0x09, 0x19, 0x01, 0x29, 0x10, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x10, 0x81, 0x02,
  0x05, 0x01, 0x09, 0x39, 0x15, 0x00, 0x25, 0x07, 0x35, 0x00, 0x46, 0x3B, 0x01, 0x65, 0x14,
  0x75, 0x04, 0x95, 0x01, 0x81, 0x42,
  0x65, 0x00, 0x45, 0x00, 0x75, 0x04, 0x95, 0x01, 0x81, 0x03,
  0x09, 0x30, 0x09, 0x31, 0x09, 0x32, 0x09, 0x35, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x04, 0x81, 0x02,
  0xC0,
};

static NimBLEServer* server;
static NimBLEHIDDevice* hid;
static NimBLECharacteristic* input[5];   // theo report id
static NimBLECharacteristic* statusChr;

static uint16_t hostConn = BLE_HS_CONN_HANDLE_NONE;    // TV / iPad
static uint16_t phoneConn = BLE_HS_CONN_HANDLE_NONE;   // iPhone
static uint32_t lastWriteMs = 0;
static bool anyHeld = false;

static void sendReport(uint8_t id, const uint8_t* data) {
  if (id < 1 || id > 4) return;
  input[id]->setValue(data, REPORT_LEN[id]);
  if (hostConn != BLE_HS_CONN_HANDLE_NONE) input[id]->notify();
}

static void releaseAll() {
  static const uint8_t zero[8] = {0};
  static const uint8_t padIdle[7] = {0, 0, 8, 0, 0, 0, 0};
  sendReport(ID_KEYBOARD, zero);
  sendReport(ID_MOUSE, zero);
  sendReport(ID_CONSUMER, zero);
  sendReport(ID_GAMEPAD, padIdle);
  anyHeld = false;
}

static void publishStatus() {
  uint8_t s = (hostConn != BLE_HS_CONN_HANDLE_NONE) ? 1 : 0;
  statusChr->setValue(&s, 1);
  statusChr->notify();
  digitalWrite(LED_BUILTIN, s ? HIGH : LOW);
}

static void keepAdvertising() {
  if (server->getConnectedCount() < CONFIG_BT_NIMBLE_MAX_CONNECTIONS) NimBLEDevice::startAdvertising();
}

class ServerCallbacks : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* s, NimBLEConnInfo& info) override {
    Serial.printf("[+] %s\n", info.getAddress().toString().c_str());
    keepAdvertising();
  }

  void onDisconnect(NimBLEServer* s, NimBLEConnInfo& info, int reason) override {
    Serial.printf("[-] %s reason=%d\n", info.getAddress().toString().c_str(), reason);
    if (info.getConnHandle() == phoneConn) {
      phoneConn = BLE_HS_CONN_HANDLE_NONE;
      releaseAll();   // iPhone rớt → nhả hết, tránh nhân vật chạy mãi
    }
    if (info.getConnHandle() == hostConn) {
      hostConn = BLE_HS_CONN_HANDLE_NONE;
      publishStatus();
    }
    keepAdvertising();
  }

  void onAuthenticationComplete(NimBLEConnInfo& info) override {
    Serial.printf("    pairing %s\n", info.isEncrypted() ? "OK" : "FAILED");
  }
};

// TV/iPad bật notify trên report = đã sẵn sàng nhận
class InputReportCallbacks : public NimBLECharacteristicCallbacks {
  void onSubscribe(NimBLECharacteristic* c, NimBLEConnInfo& info, uint16_t subValue) override {
    if (subValue) {
      if (hostConn != info.getConnHandle()) {
        hostConn = info.getConnHandle();
        // Xin khoảng kết nối ngắn (7.5–11.25 ms) cho phản hồi nhanh
        server->updateConnParams(hostConn, 6, 9, 0, 400);
        publishStatus();
      }
    } else if (info.getConnHandle() == hostConn && c == input[ID_KEYBOARD]) {
      hostConn = BLE_HS_CONN_HANDLE_NONE;
      publishStatus();
    }
  }
};

// iPhone ghi report vào đây
class BridgeCallbacks : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* c, NimBLEConnInfo& info) override {
    if (phoneConn != info.getConnHandle()) {
      phoneConn = info.getConnHandle();
      // iOS chấp nhận tối thiểu 15 ms
      server->updateConnParams(phoneConn, 12, 24, 0, 400);
    }
    lastWriteMs = millis();
    NimBLEAttValue v = c->getValue();
    const uint8_t* d = v.data();
    size_t n = v.length();
    if (n == 8) { sendReport(ID_KEYBOARD, d); anyHeld = true; return; }   // app cũ
    if (n < 2) return;
    uint8_t id = d[0];
    if (id < 1 || id > 4 || n - 1 < REPORT_LEN[id]) return;
    sendReport(id, d + 1);
    anyHeld = true;
  }
};

void setup() {
  Serial.begin(115200);
  pinMode(LED_BUILTIN, OUTPUT);

  NimBLEDevice::init(DEVICE_NAME);
  NimBLEDevice::setPower(9);
  NimBLEDevice::setSecurityAuth(true, false, true);
  NimBLEDevice::setSecurityIOCap(BLE_HS_IO_NO_INPUT_OUTPUT);

  server = NimBLEDevice::createServer();
  server->setCallbacks(new ServerCallbacks());

  hid = new NimBLEHIDDevice(server);
  hid->setManufacturer("PhoneKeys");
  hid->setPnp(0x02, 0xe502, 0xa112, 0x0300);
  hid->setHidInfo(0x00, 0x01);
  hid->setReportMap((uint8_t*)REPORT_MAP, sizeof(REPORT_MAP));
  static InputReportCallbacks inputCb;
  for (uint8_t id = 1; id <= 4; id++) {
    input[id] = hid->getInputReport(id);
    input[id]->setCallbacks(&inputCb);
  }
  hid->getOutputReport(ID_KEYBOARD);   // đèn Caps Lock (bỏ qua)
  hid->setBatteryLevel(100);

  NimBLEService* bridge = server->createService(BRIDGE_SERVICE_UUID);
  NimBLECharacteristic* reportChr = bridge->createCharacteristic(
      BRIDGE_REPORT_UUID, NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_NR);
  reportChr->setCallbacks(new BridgeCallbacks());
  statusChr = bridge->createCharacteristic(BRIDGE_STATUS_UUID, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY);
  uint8_t s0 = 0;
  statusChr->setValue(&s0, 1);

  server->start();

  NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
  adv->setAppearance(0x03C0);   // HID generic
  adv->addServiceUUID(hid->getHidService()->getUUID());
  adv->setName(DEVICE_NAME);
  NimBLEAdvertisementData scanResp;
  scanResp.addServiceUUID(NimBLEUUID(BRIDGE_SERVICE_UUID));
  adv->setScanResponseData(scanResp);
  adv->enableScanResponse(true);
  adv->start();

  Serial.println("PhoneKeys Bridge ready");
}

void loop() {
  // An toàn: iPhone im lặng > 3 giây (app bị tắt / ra nền) → nhả hết
  // (app gửi gói giữ kết nối mỗi giây khi đang mở).
  if (anyHeld && millis() - lastWriteMs > 3000) releaseAll();
  delay(50);
}
