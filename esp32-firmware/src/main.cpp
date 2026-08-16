#include <Arduino.h>
#include <Wire.h>
#include <driver/gpio.h>
#include <math.h>
#include <string.h>

constexpr uint8_t BUTTON_PINS[4] = {27, 14, 12, 13};
constexpr uint8_t RELAY_PINS[4] = {26, 25, 33, 32};

constexpr uint8_t SDA_PIN = 21;
constexpr uint8_t SCL_PIN = 22;
constexpr uint8_t ADS7828_ADDRESS = 0x48;
constexpr uint8_t ADS_CHANNELS = 5; // Используются только CH0-CH4
constexpr uint8_t PRESSURE_CHANNELS = ADS_CHANNELS;
constexpr uint8_t ADC_SAMPLE_COUNT = 10;
constexpr float VREF = 2.5f;
constexpr float SHUNT_OHM = 120.0f;
constexpr float CURRENT_MIN_MA = 4.0f;
constexpr float CURRENT_MAX_MA = 20.0f;
constexpr float PRESSURE_MAX_BAR = 250.0f;

constexpr uint8_t SCALE1_A_PIN = 16;
constexpr uint8_t SCALE1_B_PIN = 17;
constexpr uint8_t SCALE2_A_PIN = 18;
constexpr uint8_t SCALE2_B_PIN = 19;
constexpr float COUNTS_PER_MM = 180.0f;

// Бинарный протокол из HelloApplication.java и DataWindow.java.
constexpr uint8_t PACKET_HEADER = 0xEE;
constexpr uint8_t DEVICE_ADDRESS = 0x01;
constexpr uint8_t CMD_STOP = 0x00;
constexpr uint8_t CMD_START = 0x01;
constexpr uint8_t CMD_HANDSHAKE = 0x04;
constexpr uint8_t CMD_PRESSURE = 0x05;
constexpr uint8_t CMD_SPEED = 0x06;
constexpr uint8_t CMD_DISPLACEMENT = 0x07;
constexpr uint8_t CMD_RELAY_FIRST = 0x10;
constexpr uint8_t CMD_INTERVAL = 0x28;
constexpr uint8_t MAX_COMMAND_DATA = 16;

float measuredAt4mA[ADS_CHANNELS] = {
    4.00f, 4.00f, 4.00f, 4.00f, 4.00f};
float measuredAt20mA[ADS_CHANNELS] = {
    20.00f, 20.00f, 20.00f, 20.00f, 20.00f};

bool relayStates[4] = {false, false, false, false};
bool buttonStableStates[4] = {HIGH, HIGH, HIGH, HIGH};
bool buttonLastReadings[4] = {HIGH, HIGH, HIGH, HIGH};
unsigned long buttonDebounceTimers[4] = {0, 0, 0, 0};
constexpr unsigned long DEBOUNCE_MS = 40;

volatile int32_t scale1Count = 0;
volatile int32_t scale2Count = 0;
volatile uint8_t scale1OldState = 0;
volatile uint8_t scale2OldState = 0;

DRAM_ATTR const int8_t quadratureTable[16] = {
    0, -1, 1, 0,
    1, 0, 0, -1,
    -1, 0, 0, 1,
    0, 1, -1, 0};

bool acquisitionRunning = false;
uint32_t sendIntervalMs = 100;
uint32_t lastSendMs = 0;
float previousDisplacement1Mm = 0.0f;
float previousDisplacement2Mm = 0.0f;
uint32_t previousMeasurementMs = 0;

enum class RxState : uint8_t {
  WAIT_HEADER, ADDRESS, COMMAND, LENGTH, DATA, CHECKSUM
};

RxState rxState = RxState::WAIT_HEADER;
uint8_t rxAddress = 0;
uint8_t rxCommand = 0;
uint8_t rxLength = 0;
uint8_t rxData[MAX_COMMAND_DATA];
uint8_t rxDataIndex = 0;
uint8_t rxChecksum = 0;

// Разбор текстовой команды интервала AA<число>BB.
uint8_t intervalParserState = 0;
uint32_t parsedInterval = 0;
bool intervalHasDigits = false;

void IRAM_ATTR scale1ISR() {
  const uint8_t newState =
      (gpio_get_level((gpio_num_t)SCALE1_A_PIN) << 1) |
      gpio_get_level((gpio_num_t)SCALE1_B_PIN);
  scale1Count += quadratureTable[(scale1OldState << 2) | newState];
  scale1OldState = newState;
}

void IRAM_ATTR scale2ISR() {
  const uint8_t newState =
      (gpio_get_level((gpio_num_t)SCALE2_A_PIN) << 1) |
      gpio_get_level((gpio_num_t)SCALE2_B_PIN);
  scale2Count += quadratureTable[(scale2OldState << 2) | newState];
  scale2OldState = newState;
}

void startScales() {
  scale1OldState = (digitalRead(SCALE1_A_PIN) << 1) | digitalRead(SCALE1_B_PIN);
  scale2OldState = (digitalRead(SCALE2_A_PIN) << 1) | digitalRead(SCALE2_B_PIN);
  attachInterrupt(digitalPinToInterrupt(SCALE1_A_PIN), scale1ISR, CHANGE);
  attachInterrupt(digitalPinToInterrupt(SCALE1_B_PIN), scale1ISR, CHANGE);
  attachInterrupt(digitalPinToInterrupt(SCALE2_A_PIN), scale2ISR, CHANGE);
  attachInterrupt(digitalPinToInterrupt(SCALE2_B_PIN), scale2ISR, CHANGE);
}

uint8_t getADS7828Command(uint8_t channel) {
  static const uint8_t commands[8] = {
      0x8C, 0xCC, 0x9C, 0xDC, 0xAC, 0xEC, 0xBC, 0xFC};
  return channel < 8 ? commands[channel] : 0;
}

int readADS7828Raw(uint8_t channel) {
  if (channel >= 8) return -1;
  Wire.beginTransmission(ADS7828_ADDRESS);
  Wire.write(getADS7828Command(channel));
  if (Wire.endTransmission() != 0) return -1;
  delayMicroseconds(100);
  if (Wire.requestFrom(ADS7828_ADDRESS, (uint8_t)2) != 2) return -1;
  const uint8_t highByte = Wire.read();
  const uint8_t lowByte = Wire.read();
  return ((highByte & 0x0F) << 8) | lowByte;
}

int readADS7828(uint8_t channel) {
  int samples[ADC_SAMPLE_COUNT];
  if (readADS7828Raw(channel) < 0) return -1;
  delayMicroseconds(200);
  for (uint8_t i = 0; i < ADC_SAMPLE_COUNT; ++i) {
    samples[i] = readADS7828Raw(channel);
    if (samples[i] < 0) return -1;
    delayMicroseconds(200);
  }
  for (uint8_t i = 0; i < ADC_SAMPLE_COUNT - 1; ++i) {
    for (uint8_t j = i + 1; j < ADC_SAMPLE_COUNT; ++j) {
      if (samples[j] < samples[i]) {
        const int value = samples[i];
        samples[i] = samples[j];
        samples[j] = value;
      }
    }
  }
  return (samples[4] + samples[5]) / 2;
}

float calibrateCurrent(uint8_t channel, float measuredCurrent) {
  const float low = measuredAt4mA[channel];
  const float high = measuredAt20mA[channel];
  if (fabsf(high - low) < 0.001f) return measuredCurrent;
  return 4.0f + (measuredCurrent - low) * 16.0f / (high - low);
}

float readPressureBar(uint8_t channel) {
  const int raw = readADS7828(channel);
  if (raw < 0) return NAN;
  const float voltage = raw * VREF / 4096.0f;
  const float current = calibrateCurrent(
      channel, voltage * 1000.0f / SHUNT_OHM);
  const float roundedCurrent = roundf(current * 10.0f) / 10.0f;
  if (roundedCurrent <= CURRENT_MIN_MA) return 0.0f;
  if (roundedCurrent >= CURRENT_MAX_MA) return PRESSURE_MAX_BAR;
  return (roundedCurrent - CURRENT_MIN_MA) * PRESSURE_MAX_BAR /
         (CURRENT_MAX_MA - CURRENT_MIN_MA);
}

void sendSignature() {
  static const uint8_t signature[5] = {0xAA, 0x55, 'I', 'G', 'R'};
  Serial.write(signature, sizeof(signature));
}

void sendPacket(uint8_t command, const uint8_t *data, uint8_t length) {
  uint8_t checksum = DEVICE_ADDRESS ^ command ^ length;
  Serial.write(PACKET_HEADER);
  Serial.write(DEVICE_ADDRESS);
  Serial.write(command);
  Serial.write(length);
  for (uint8_t i = 0; i < length; ++i) {
    Serial.write(data[i]);
    checksum ^= data[i];
  }
  Serial.write(checksum);
}

void sendFloatPacket(uint8_t command, const float *values, uint8_t count) {
  uint8_t data[PRESSURE_CHANNELS * sizeof(float)];
  const uint8_t length = count * sizeof(float);
  memcpy(data, values, length); // ESP32 и ByteBuffer Java используют little-endian
  sendPacket(command, data, length);
}

void sendRelayState(uint8_t relayIndex) {
  const uint8_t state = relayStates[relayIndex] ? 1 : 0;
  sendPacket(CMD_RELAY_FIRST + relayIndex, &state, 1);
}

void setRelay(uint8_t relayIndex, bool enabled, bool notifyJava = true) {
  if (relayIndex >= 4) return;
  // В Java реле 1 и 2 взаимоисключающие.
  if (enabled && relayIndex < 2) {
    const uint8_t other = relayIndex == 0 ? 1 : 0;
    if (relayStates[other]) {
      relayStates[other] = false;
      digitalWrite(RELAY_PINS[other], LOW);
      if (notifyJava) sendRelayState(other);
    }
  }
  relayStates[relayIndex] = enabled;
  digitalWrite(RELAY_PINS[relayIndex], enabled ? HIGH : LOW);
  if (notifyJava) sendRelayState(relayIndex);
}

void startAcquisition() {
  acquisitionRunning = true;
  lastSendMs = millis() - sendIntervalMs;
  previousMeasurementMs = 0;
}

void stopAcquisition() {
  acquisitionRunning = false;
}

void sendIntervalConfirmation() {
  uint8_t data[4];
  data[0] = (uint8_t)(sendIntervalMs & 0xFF);
  data[1] = (uint8_t)((sendIntervalMs >> 8) & 0xFF);
  data[2] = (uint8_t)((sendIntervalMs >> 16) & 0xFF);
  data[3] = (uint8_t)((sendIntervalMs >> 24) & 0xFF);
  sendPacket(CMD_INTERVAL, data, sizeof(data));
}

void handleCommand(uint8_t command, const uint8_t *data, uint8_t length) {
  if (command == CMD_START && length == 0) {
    startAcquisition();
    return;
  }
  if (command == CMD_STOP && length == 0) {
    stopAcquisition();
    return;
  }
  if (command >= CMD_RELAY_FIRST && command < CMD_RELAY_FIRST + 4 &&
      length == 1 && data[0] <= 1) {
    setRelay(command - CMD_RELAY_FIRST, data[0] == 1);
  }
}

void resetBinaryParser() {
  rxState = RxState::WAIT_HEADER;
  rxDataIndex = 0;
}

void parseIntervalByte(uint8_t value) {
  switch (intervalParserState) {
    case 0:
      intervalParserState = (value == 'A') ? 1 : 0;
      break;
    case 1:
      if (value == 'A') {
        intervalParserState = 2;
        parsedInterval = 0;
        intervalHasDigits = false;
      } else {
        intervalParserState = 0;
      }
      break;
    case 2:
      if (value >= '0' && value <= '9') {
        intervalHasDigits = true;
        if (parsedInterval <= 60000)
          parsedInterval = parsedInterval * 10 + (value - '0');
      } else if (value == 'B' && intervalHasDigits) {
        intervalParserState = 3;
      } else {
        intervalParserState = 0;
      }
      break;
    case 3:
      if (value == 'B' && parsedInterval >= 5 && parsedInterval <= 60000) {
        sendIntervalMs = parsedInterval;
        sendIntervalConfirmation();
      }
      intervalParserState = 0;
      break;
  }
}

void parseSerialByte(uint8_t value) {
  if (rxState == RxState::WAIT_HEADER) {
    if (value == PACKET_HEADER) {
      rxState = RxState::ADDRESS;
      intervalParserState = 0;
    } else {
      parseIntervalByte(value);
    }
    return;
  }

  switch (rxState) {
    case RxState::ADDRESS:
      rxAddress = value;
      if (rxAddress != DEVICE_ADDRESS) resetBinaryParser();
      else rxState = RxState::COMMAND;
      break;
    case RxState::COMMAND:
      rxCommand = value;
      // HelloApplication отправляет короткое рукопожатие EE 01 04.
      if (rxCommand == CMD_HANDSHAKE) {
        sendSignature();
        resetBinaryParser();
      } else {
        rxState = RxState::LENGTH;
      }
      break;
    case RxState::LENGTH:
      rxLength = value;
      rxDataIndex = 0;
      rxChecksum = rxAddress ^ rxCommand ^ rxLength;
      if (rxLength > MAX_COMMAND_DATA) resetBinaryParser();
      else rxState = rxLength == 0 ? RxState::CHECKSUM : RxState::DATA;
      break;
    case RxState::DATA:
      rxData[rxDataIndex++] = value;
      rxChecksum ^= value;
      if (rxDataIndex == rxLength) rxState = RxState::CHECKSUM;
      break;
    case RxState::CHECKSUM:
      if (value == rxChecksum) handleCommand(rxCommand, rxData, rxLength);
      resetBinaryParser();
      break;
    case RxState::WAIT_HEADER:
      break;
  }
}

void processSerialInput() {
  while (Serial.available() > 0) parseSerialByte((uint8_t)Serial.read());
}

void updateButtons() {
  const unsigned long now = millis();
  for (uint8_t i = 0; i < 4; ++i) {
    const bool reading = digitalRead(BUTTON_PINS[i]);
    if (reading != buttonLastReadings[i]) {
      buttonLastReadings[i] = reading;
      buttonDebounceTimers[i] = now;
    }
    if (now - buttonDebounceTimers[i] >= DEBOUNCE_MS &&
        reading != buttonStableStates[i]) {
      buttonStableStates[i] = reading;
      if (reading == LOW) setRelay(i, !relayStates[i]);
    }
  }
}

void readDisplacements(float &displacement1Mm, float &displacement2Mm) {
  noInterrupts();
  const int32_t localScale1 = scale1Count;
  const int32_t localScale2 = scale2Count;
  interrupts();
  displacement1Mm = (float)localScale1 / COUNTS_PER_MM;
  displacement2Mm = (float)localScale2 / COUNTS_PER_MM;
}

void sendTelemetry() {
  float pressures[PRESSURE_CHANNELS];
  for (uint8_t channel = 0; channel < PRESSURE_CHANNELS; ++channel)
    pressures[channel] = readPressureBar(channel);

  // Чтение ADS занимает заметное время. Если за это время пришёл стоп,
  // принимаем его до отправки сформированной выборки.
  processSerialInput();
  if (!acquisitionRunning) return;

  float displacement[2];
  readDisplacements(displacement[0], displacement[1]);

  const uint32_t now = millis();
  float speeds[2] = {0.0f, 0.0f};
  if (previousMeasurementMs != 0) {
    const float seconds = (now - previousMeasurementMs) / 1000.0f;
    if (seconds > 0.0f) {
      speeds[0] = (displacement[0] - previousDisplacement1Mm) / 1000.0f / seconds;
      speeds[1] = (displacement[1] - previousDisplacement2Mm) / 1000.0f / seconds;
    }
  }
  previousDisplacement1Mm = displacement[0];
  previousDisplacement2Mm = displacement[1];
  previousMeasurementMs = now;

  sendFloatPacket(CMD_PRESSURE, pressures, PRESSURE_CHANNELS);
  sendFloatPacket(CMD_SPEED, speeds, 2);
  sendFloatPacket(CMD_DISPLACEMENT, displacement, 2);
}

void setup() {
  Serial.begin(115200);
  for (uint8_t i = 0; i < 4; ++i) {
    pinMode(BUTTON_PINS[i], INPUT_PULLUP);
    buttonStableStates[i] = digitalRead(BUTTON_PINS[i]);
    buttonLastReadings[i] = buttonStableStates[i];
    pinMode(RELAY_PINS[i], OUTPUT);
    digitalWrite(RELAY_PINS[i], LOW);
  }

  pinMode(SCALE1_A_PIN, INPUT);
  pinMode(SCALE1_B_PIN, INPUT);
  pinMode(SCALE2_A_PIN, INPUT);
  pinMode(SCALE2_B_PIN, INPUT);
  startScales();

  Wire.begin(SDA_PIN, SCL_PIN);
  Wire.setClock(100000);
  Wire.setTimeOut(50);

  sendSignature();
}

void loop() {
  // Сначала принимаем команды: стоп имеет приоритет над очередной отправкой.
  processSerialInput();
  updateButtons();

  const uint32_t now = millis();
  if (acquisitionRunning && now - lastSendMs >= sendIntervalMs) {
    lastSendMs = now;
    sendTelemetry();
  }
}
