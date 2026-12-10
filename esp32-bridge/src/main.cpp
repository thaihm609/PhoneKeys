// PhoneKeys Bridge – firmware cho ESP32 (NimBLE-Arduino 2.x)
//
// ESP32 cùng lúc làm 2 việc:
//  1. Là một BÀN PHÍM BLE (HID over GATT) → iPad / Android TV ghép đôi như bàn phím thật.
//  2. Mở một dịch vụ BLE riêng → app PhoneKeys trên iPhone ghi report 8 byte vào đây,
//     ESP32 chuyển nguyên report đó sang bàn phím.
//
// Report 8 byte: [modifier, 0, key1, key2, key3, key4, key5, key6]  (chuẩn HID boot keyboard)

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

static const uint8_t REPORT_MAP[] = {
  0x05, 0x01, 0x09, 0x06, 0xA1, 0x01,       // Generic Desktop / Keyboard / Collection
  0x85, 0x01,                               //   Report ID 1
  0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7,       //   Modifier keys
  0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
  0x95, 0x01, 0x75, 0x08, 0x81, 0x01,       //   Reserved byte
  0x95, 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x91, 0x02,  // LEDs
  0x95, 0x01, 0x75, 0x03, 0x91, 0x01,       //   LED padding
  0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65,
  0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00,  // 6 keys
  0xC0
};

static NimBLEServer* server;
static NimBLEHIDDevice* hid;
static NimBLECharacteristic* inputReport;
static NimBLECharacteristic* statusChr;

static uint16_t hostConn = BLE_HS_CONN_HANDLE_NONE;    // TV / iPad
static uint16_t phoneConn = BLE_HS_CONN_HANDLE_NONE;   // iPhone
static uint8_t lastReport[8] = {0};
static uint32_t lastWriteMs = 0;

static void sendReport(const uint8_t* r) {
  memcpy(lastReport, r, 8);
  inputReport->setValue(lastReport, 8);
  if (hostConn != BLE_HS_CONN_HANDLE_NONE) inputReport->notify();
}

static void releaseAll() {
  static const uint8_t zero[8] = {0};
  sendReport(zero);
}

static void publishStatus() {
  uint8_t s = (hostConn != BLE_HS_CONN_HANDLE_NONE) ? 1 : 0;
  statusChr->setValue(&s, 1);
  statusChr->notify();
  digitalWrite(LED_BUILTIN, s ? HIGH : LOW);
}

static void keepAdvertising() {
  if (server->getConnectedCount() < CONFIG_BT_NIMBLE_MAX_CONNECTIONS) {
    NimBLEDevice::startAdvertising();
  }
}

class ServerCallbacks : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* s, NimBLEConnInfo& info) override {
    Serial.printf("[+] %s\n", info.getAddress().toString().c_str());
    keepAdvertising();   // vẫn quảng bá để máy thứ hai (iPhone hoặc TV) nối được
  }

  void onDisconnect(NimBLEServer* s, NimBLEConnInfo& info, int reason) override {
    Serial.printf("[-] %s reason=%d\n", info.getAddress().toString().c_str(), reason);
    if (info.getConnHandle() == phoneConn) {
      phoneConn = BLE_HS_CONN_HANDLE_NONE;
      releaseAll();      // iPhone rớt kết nối → nhả hết phím, tránh nhân vật chạy mãi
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

// TV/iPad bật notify trên input report = đã sẵn sàng nhận phím
class InputReportCallbacks : public NimBLECharacteristicCallbacks {
  void onSubscribe(NimBLECharacteristic* c, NimBLEConnInfo& info, uint16_t subValue) override {
    hostConn = subValue ? info.getConnHandle() : BLE_HS_CONN_HANDLE_NONE;
    Serial.printf("    host %s\n", subValue ? "subscribed" : "unsubscribed");
    publishStatus();
  }
};

// iPhone ghi report vào đây
class BridgeCallbacks : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* c, NimBLEConnInfo& info) override {
    phoneConn = info.getConnHandle();
    lastWriteMs = millis();
    NimBLEAttValue v = c->getValue();
    if (v.length() >= 8) sendReport(v.data());
  }
};

void setup() {
  Serial.begin(115200);
  pinMode(LED_BUILTIN, OUTPUT);

  NimBLEDevice::init(DEVICE_NAME);
  NimBLEDevice::setPower(9);                                  // dBm, tối đa cho tầm xa
  NimBLEDevice::setSecurityAuth(true, false, true);           // bonding, không MITM, secure connections
  NimBLEDevice::setSecurityIOCap(BLE_HS_IO_NO_INPUT_OUTPUT);  // ghép đôi không cần mã PIN

  server = NimBLEDevice::createServer();
  server->setCallbacks(new ServerCallbacks());

  // --- Bàn phím HID ---
  hid = new NimBLEHIDDevice(server);
  hid->setManufacturer("PhoneKeys");
  hid->setPnp(0x02, 0xe502, 0xa111, 0x0210);
  hid->setHidInfo(0x00, 0x01);
  hid->setReportMap((uint8_t*)REPORT_MAP, sizeof(REPORT_MAP));
  inputReport = hid->getInputReport(1);
  inputReport->setCallbacks(new InputReportCallbacks());
  hid->getOutputReport(1);   // đèn Caps Lock… (bỏ qua nội dung)
  hid->setBatteryLevel(100);

  // --- Dịch vụ cầu nối cho iPhone (không cần ghép đôi) ---
  NimBLEService* bridge = server->createService(BRIDGE_SERVICE_UUID);
  NimBLECharacteristic* reportChr = bridge->createCharacteristic(
      BRIDGE_REPORT_UUID, NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_NR);
  reportChr->setCallbacks(new BridgeCallbacks());
  statusChr = bridge->createCharacteristic(
      BRIDGE_STATUS_UUID, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY);
  uint8_t s0 = 0;
  statusChr->setValue(&s0, 1);

  server->start();

  // --- Quảng bá: gói chính cho iPad/TV nhận ra bàn phím, gói phụ cho app iPhone ---
  NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
  adv->setAppearance(0x03C1);                                  // Keyboard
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
  // An toàn: iPhone im lặng > 3 giây mà vẫn còn phím đang giữ → nhả hết
  // (app iOS gửi lại report mỗi 1 giây khi đang giữ phím).
  bool anyHeld = false;
  for (int i = 0; i < 8; i++) if (lastReport[i]) { anyHeld = true; break; }
  if (anyHeld && millis() - lastWriteMs > 3000) releaseAll();
  delay(50);
}
