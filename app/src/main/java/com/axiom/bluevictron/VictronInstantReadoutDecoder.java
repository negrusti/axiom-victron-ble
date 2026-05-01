package com.axiom.bluevictron;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class VictronInstantReadoutDecoder {
    public static final int VICTRON_COMPANY_ID = 0x02E1;

    private static final int MODE_SOLAR_CHARGER = 0x01;
    private static final int MODE_BATTERY_MONITOR = 0x02;
    private static final int MODE_INVERTER = 0x03;
    private static final int MODE_DC_DC_CONVERTER = 0x04;
    private static final int MODE_ORION_XS = 0x0F;

    private static final Map<Integer, String> PRODUCT_NAMES = new LinkedHashMap<>();

    static {
        PRODUCT_NAMES.put(0xA053, "SmartSolar Charger MPPT 75/15");
        PRODUCT_NAMES.put(0xA055, "SmartSolar Charger MPPT 100/15");
        PRODUCT_NAMES.put(0xA056, "SmartSolar Charger MPPT 100/30");
        PRODUCT_NAMES.put(0xA057, "SmartSolar Charger MPPT 100/50");
        PRODUCT_NAMES.put(0xA061, "SmartSolar Charger MPPT 150/45");
        PRODUCT_NAMES.put(0xA062, "SmartSolar Charger MPPT 150/60");
        PRODUCT_NAMES.put(0xA380, "BMV-710 Smart");
        PRODUCT_NAMES.put(0xA381, "BMV-712 Smart");
        PRODUCT_NAMES.put(0xA389, "SmartShunt 500A/50mV");
        PRODUCT_NAMES.put(0xA38A, "SmartShunt 1000A/50mV");
        PRODUCT_NAMES.put(0xA38B, "SmartShunt 2000A/50mV");
        PRODUCT_NAMES.put(0xA3A4, "Smart Battery Sense");
        PRODUCT_NAMES.put(0xA3A5, "Smart Battery Sense");
        PRODUCT_NAMES.put(0xA3C0, "Orion Smart 12/12-18A");
        PRODUCT_NAMES.put(0xA3C8, "Orion Smart 12/12-30A");
        PRODUCT_NAMES.put(0xA3F0, "Smart BuckBoost 12/12-50A");
    }

    private VictronInstantReadoutDecoder() {
    }

    public static boolean isVictronInstantReadout(byte[] data) {
        return data.length >= 8 && (data[0] & 0xFF) == 0x10;
    }

    public static Inspection inspect(byte[] data) {
        int modelId = readUInt16Le(data, 2);
        int mode = data[4] & 0xFF;
        return new Inspection(modelId, mode, resolveProductName(modelId), resolveModeName(modelId, mode));
    }

    public static DecodedReadout decode(byte[] data, byte[] key, String displayName, String address, int rssi)
            throws DecodeException, KeyMismatchException {
        if (!isVictronInstantReadout(data)) {
            throw new DecodeException("Not a Victron instant readout advertisement");
        }

        Inspection inspection = inspect(data);
        byte[] decrypted = decrypt(data, key);
        String title = isBlank(displayName) ? inspection.productName : displayName.trim();

        String primaryLine;
        String secondaryLine;

        switch (inspection.mode) {
            case MODE_BATTERY_MONITOR: {
                BatteryMetrics metrics = parseBatteryMonitor(inspection.modelId, decrypted);
                primaryLine = joinMetrics(
                        formatValue(metrics.voltage, "%.2f V"),
                        formatSignedValue(metrics.current, "%+.2f A"),
                        formatValue(metrics.soc, "%.1f %%")
                );
                secondaryLine = joinMetrics(
                        metrics.auxLabel,
                        formatValue(metrics.consumedAh, "%.1f Ah"),
                        formatValue(metrics.remainingMinutes, "%.0f min")
                );
                break;
            }
            case MODE_SOLAR_CHARGER: {
                SolarMetrics metrics = parseSolarCharger(decrypted);
                primaryLine = joinMetrics(
                        formatValue(metrics.batteryVoltage, "%.2f V"),
                        formatValue(metrics.batteryChargingCurrent, "%.1f A"),
                        formatValue(metrics.solarPower, "%.0f W")
                );
                secondaryLine = joinMetrics(
                        metrics.chargeState,
                        metrics.chargerError,
                        formatValue(metrics.yieldToday, "%.0f Wh")
                );
                break;
            }
            case MODE_INVERTER: {
                InverterMetrics metrics = parseInverter(decrypted);
                primaryLine = joinMetrics(
                        formatValue(metrics.batteryVoltage, "%.2f V"),
                        formatValue(metrics.acApparentPower, "%.0f VA"),
                        formatValue(metrics.acVoltage, "%.2f V")
                );
                secondaryLine = joinMetrics(
                        metrics.deviceState,
                        metrics.alarm,
                        formatValue(metrics.acCurrent, "%.1f A")
                );
                break;
            }
            case MODE_DC_DC_CONVERTER: {
                DcDcMetrics metrics = parseDcDcConverter(decrypted);
                primaryLine = joinMetrics(
                        formatValue(metrics.inputVoltage, "%.2f V in"),
                        formatValue(metrics.outputVoltage, "%.2f V out")
                );
                secondaryLine = joinMetrics(
                        metrics.deviceState,
                        metrics.chargerError,
                        metrics.offReason
                );
                break;
            }
            case MODE_ORION_XS: {
                OrionXsMetrics metrics = parseOrionXs(decrypted);
                primaryLine = joinMetrics(
                        formatValue(metrics.inputVoltage, "%.2f V in"),
                        formatValue(metrics.outputVoltage, "%.2f V out"),
                        formatValue(metrics.outputCurrent, "%.1f A out")
                );
                secondaryLine = joinMetrics(
                        metrics.deviceState,
                        metrics.chargerError,
                        formatValue(metrics.inputCurrent, "%.1f A in")
                );
                break;
            }
            default:
                primaryLine = "Unsupported instant readout mode: " + inspection.modeName;
                secondaryLine = inspection.productName;
                break;
        }

        return new DecodedReadout(title, address, rssi, inspection.productName, primaryLine, secondaryLine);
    }

    private static byte[] decrypt(byte[] data, byte[] key) throws DecodeException, KeyMismatchException {
        if (key.length != 16) {
            throw new DecodeException("Advertisement key must be 16 bytes");
        }

        byte[] encryptedData = Arrays.copyOfRange(data, 7, data.length);
        if (encryptedData.length == 0) {
            throw new DecodeException("Advertisement payload is empty");
        }
        if (encryptedData[0] != key[0]) {
            throw new KeyMismatchException();
        }

        byte[] iv = new byte[16];
        iv[0] = data[5];
        iv[1] = data[6];

        try {
            Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return cipher.doFinal(Arrays.copyOfRange(encryptedData, 1, encryptedData.length));
        } catch (GeneralSecurityException e) {
            throw new DecodeException("AES decrypt failed", e);
        }
    }

    private static BatteryMetrics parseBatteryMonitor(int modelId, byte[] decrypted) {
        BitReader reader = new BitReader(decrypted);
        int remainingMinsRaw = reader.readUnsignedInt(16);
        int voltageRaw = reader.readSignedInt(16);
        reader.readUnsignedInt(16);
        int auxRaw = reader.readUnsignedInt(16);
        int auxMode = reader.readUnsignedInt(2);
        int currentRaw = reader.readSignedInt(22);
        int consumedAhRaw = reader.readUnsignedInt(20);
        int socRaw = reader.readUnsignedInt(10);

        String auxLabel = null;
        if (modelId == 0xA3A4 || modelId == 0xA3A5) {
            auxLabel = formatValue(auxRaw != 0xFFFF ? (auxRaw / 100.0) - 273.15 : null, "%.1f C");
        } else if (auxMode == 0) {
            auxLabel = "Starter " + formatValue((double) toSignedInt(auxRaw, 16) / 100.0, "%.2f V");
        } else if (auxMode == 1) {
            auxLabel = "Midpoint " + formatValue(auxRaw / 100.0, "%.2f V");
        } else if (auxMode == 2) {
            auxLabel = "Temp " + formatValue((auxRaw / 100.0) - 273.15, "%.1f C");
        }

        return new BatteryMetrics(
                remainingMinsRaw != 0xFFFF ? (double) remainingMinsRaw : null,
                voltageRaw != 0x7FFF ? voltageRaw / 100.0 : null,
                currentRaw != 0x3FFFFF ? currentRaw / 1000.0 : null,
                consumedAhRaw != 0xFFFFF ? (-consumedAhRaw / 10.0) : null,
                socRaw != 0x3FF ? socRaw / 10.0 : null,
                auxLabel
        );
    }

    private static SolarMetrics parseSolarCharger(byte[] decrypted) {
        BitReader reader = new BitReader(decrypted);
        int chargeState = reader.readUnsignedInt(8);
        int chargerError = reader.readUnsignedInt(8);
        int batteryVoltageRaw = reader.readSignedInt(16);
        int batteryChargingCurrentRaw = reader.readSignedInt(16);
        int yieldTodayRaw = reader.readUnsignedInt(16);
        int solarPowerRaw = reader.readUnsignedInt(16);
        int externalDeviceLoadRaw = reader.readUnsignedInt(9);

        return new SolarMetrics(
                batteryVoltageRaw != 0x7FFF ? batteryVoltageRaw / 100.0 : null,
                batteryChargingCurrentRaw != 0x7FFF ? batteryChargingCurrentRaw / 10.0 : null,
                yieldTodayRaw != 0xFFFF ? yieldTodayRaw * 10.0 : null,
                solarPowerRaw != 0xFFFF ? (double) solarPowerRaw : null,
                externalDeviceLoadRaw != 0x1FF ? externalDeviceLoadRaw / 10.0 : null,
                operationModeName(chargeState),
                chargerErrorName(chargerError)
        );
    }

    private static InverterMetrics parseInverter(byte[] decrypted) {
        BitReader reader = new BitReader(decrypted);
        int deviceState = reader.readUnsignedInt(8);
        int alarm = reader.readUnsignedInt(16);
        int batteryVoltageRaw = reader.readSignedInt(16);
        int acApparentPowerRaw = reader.readUnsignedInt(16);
        int acVoltageRaw = reader.readUnsignedInt(15);
        int acCurrentRaw = reader.readUnsignedInt(11);

        return new InverterMetrics(
                batteryVoltageRaw != 0x7FFF ? batteryVoltageRaw / 100.0 : null,
                acApparentPowerRaw != 0xFFFF ? (double) acApparentPowerRaw : null,
                acVoltageRaw != 0x7FFF ? acVoltageRaw / 100.0 : null,
                acCurrentRaw != 0x7FF ? acCurrentRaw / 10.0 : null,
                operationModeName(deviceState),
                alarm > 0 ? "Alarm " + alarm : null
        );
    }

    private static DcDcMetrics parseDcDcConverter(byte[] decrypted) {
        BitReader reader = new BitReader(decrypted);
        int deviceState = reader.readUnsignedInt(8);
        int chargerError = reader.readUnsignedInt(8);
        int inputVoltageRaw = reader.readUnsignedInt(16);
        int outputVoltageRaw = reader.readSignedInt(16);
        long offReason = Integer.toUnsignedLong(reader.readUnsignedInt(32));

        return new DcDcMetrics(
                inputVoltageRaw != 0xFFFF ? inputVoltageRaw / 100.0 : null,
                outputVoltageRaw != 0x7FFF ? outputVoltageRaw / 100.0 : null,
                operationModeName(deviceState),
                chargerErrorName(chargerError),
                offReason == 0 ? null : String.format(Locale.US, "Off reason 0x%08X", offReason)
        );
    }

    private static OrionXsMetrics parseOrionXs(byte[] decrypted) {
        BitReader reader = new BitReader(decrypted);
        int deviceState = reader.readUnsignedInt(8);
        int chargerError = reader.readUnsignedInt(8);
        int outputVoltageRaw = reader.readUnsignedInt(16);
        int outputCurrentRaw = reader.readUnsignedInt(16);
        int inputVoltageRaw = reader.readUnsignedInt(16);
        int inputCurrentRaw = reader.readUnsignedInt(16);

        return new OrionXsMetrics(
                inputVoltageRaw != 0xFFFF ? inputVoltageRaw / 100.0 : null,
                inputCurrentRaw != 0xFFFF ? inputCurrentRaw / 10.0 : null,
                outputVoltageRaw != 0xFFFF ? outputVoltageRaw / 100.0 : null,
                outputCurrentRaw != 0xFFFF ? outputCurrentRaw / 10.0 : null,
                operationModeName(deviceState),
                chargerErrorName(chargerError)
        );
    }

    private static int readUInt16Le(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF) | ((bytes[offset + 1] & 0xFF) << 8);
    }

    private static int toSignedInt(int value, int numBits) {
        int signBit = 1 << (numBits - 1);
        return (value & signBit) != 0 ? value - (1 << numBits) : value;
    }

    private static String resolveProductName(int modelId) {
        String name = PRODUCT_NAMES.get(modelId);
        return name != null ? name : String.format(Locale.US, "Victron model 0x%04X", modelId);
    }

    private static String resolveModeName(int modelId, int mode) {
        if (modelId == 0xA3A4 || modelId == 0xA3A5) {
            return "Battery Sense";
        }
        switch (mode) {
            case MODE_SOLAR_CHARGER:
                return "Solar charger";
            case MODE_BATTERY_MONITOR:
                return "Battery monitor";
            case MODE_INVERTER:
                return "Inverter";
            case MODE_DC_DC_CONVERTER:
                return "DC-DC converter";
            case MODE_ORION_XS:
                return "Orion XS";
            default:
                return String.format(Locale.US, "mode 0x%02X", mode);
        }
    }

    private static String operationModeName(int value) {
        switch (value) {
            case 0:
                return "Off";
            case 3:
                return "Bulk";
            case 4:
                return "Absorption";
            case 5:
                return "Float";
            case 6:
                return "Storage";
            case 9:
                return "Inverting";
            case 249:
                return "Active";
            case 252:
                return "External control";
            case 255:
                return null;
            default:
                return "State " + value;
        }
    }

    private static String chargerErrorName(int value) {
        if (value == 0xFF) {
            return null;
        }
        if (value == 0) {
            return "No error";
        }
        return "Error " + value;
    }

    private static String formatValue(Double value, String format) {
        return value != null ? String.format(Locale.US, format, value) : null;
    }

    private static String formatSignedValue(Double value, String format) {
        return value != null ? String.format(Locale.US, format, value) : null;
    }

    private static String joinMetrics(String... values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (isBlank(value)) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append("  |  ");
            }
            builder.append(value);
        }
        return builder.length() > 0 ? builder.toString() : null;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    public static final class Inspection {
        public final int modelId;
        public final int mode;
        public final String productName;
        public final String modeName;

        private Inspection(int modelId, int mode, String productName, String modeName) {
            this.modelId = modelId;
            this.mode = mode;
            this.productName = productName;
            this.modeName = modeName;
        }
    }

    public static final class DecodedReadout {
        public final String displayName;
        public final String address;
        public final int rssi;
        public final String productName;
        public final String primaryLine;
        public final String secondaryLine;

        private DecodedReadout(String displayName, String address, int rssi, String productName,
                               String primaryLine, String secondaryLine) {
            this.displayName = displayName;
            this.address = address;
            this.rssi = rssi;
            this.productName = productName;
            this.primaryLine = primaryLine;
            this.secondaryLine = secondaryLine;
        }
    }

    public static class DecodeException extends Exception {
        public DecodeException(String message) {
            super(message);
        }

        public DecodeException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static class KeyMismatchException extends Exception {
    }

    private static final class BatteryMetrics {
        private final Double remainingMinutes;
        private final Double voltage;
        private final Double current;
        private final Double consumedAh;
        private final Double soc;
        private final String auxLabel;

        private BatteryMetrics(Double remainingMinutes, Double voltage, Double current,
                               Double consumedAh, Double soc, String auxLabel) {
            this.remainingMinutes = remainingMinutes;
            this.voltage = voltage;
            this.current = current;
            this.consumedAh = consumedAh;
            this.soc = soc;
            this.auxLabel = auxLabel;
        }
    }

    private static final class SolarMetrics {
        private final Double batteryVoltage;
        private final Double batteryChargingCurrent;
        private final Double yieldToday;
        private final Double solarPower;
        @SuppressWarnings("unused")
        private final Double externalDeviceLoad;
        private final String chargeState;
        private final String chargerError;

        private SolarMetrics(Double batteryVoltage, Double batteryChargingCurrent, Double yieldToday,
                             Double solarPower, Double externalDeviceLoad, String chargeState,
                             String chargerError) {
            this.batteryVoltage = batteryVoltage;
            this.batteryChargingCurrent = batteryChargingCurrent;
            this.yieldToday = yieldToday;
            this.solarPower = solarPower;
            this.externalDeviceLoad = externalDeviceLoad;
            this.chargeState = chargeState;
            this.chargerError = chargerError;
        }
    }

    private static final class InverterMetrics {
        private final Double batteryVoltage;
        private final Double acApparentPower;
        private final Double acVoltage;
        private final Double acCurrent;
        private final String deviceState;
        private final String alarm;

        private InverterMetrics(Double batteryVoltage, Double acApparentPower, Double acVoltage,
                                Double acCurrent, String deviceState, String alarm) {
            this.batteryVoltage = batteryVoltage;
            this.acApparentPower = acApparentPower;
            this.acVoltage = acVoltage;
            this.acCurrent = acCurrent;
            this.deviceState = deviceState;
            this.alarm = alarm;
        }
    }

    private static final class DcDcMetrics {
        private final Double inputVoltage;
        private final Double outputVoltage;
        private final String deviceState;
        private final String chargerError;
        private final String offReason;

        private DcDcMetrics(Double inputVoltage, Double outputVoltage, String deviceState,
                            String chargerError, String offReason) {
            this.inputVoltage = inputVoltage;
            this.outputVoltage = outputVoltage;
            this.deviceState = deviceState;
            this.chargerError = chargerError;
            this.offReason = offReason;
        }
    }

    private static final class OrionXsMetrics {
        private final Double inputVoltage;
        private final Double inputCurrent;
        private final Double outputVoltage;
        private final Double outputCurrent;
        private final String deviceState;
        private final String chargerError;

        private OrionXsMetrics(Double inputVoltage, Double inputCurrent, Double outputVoltage,
                               Double outputCurrent, String deviceState, String chargerError) {
            this.inputVoltage = inputVoltage;
            this.inputCurrent = inputCurrent;
            this.outputVoltage = outputVoltage;
            this.outputCurrent = outputCurrent;
            this.deviceState = deviceState;
            this.chargerError = chargerError;
        }
    }

    private static final class BitReader {
        private final byte[] data;
        private int index;

        private BitReader(byte[] data) {
            this.data = data;
        }

        private int readBit() {
            int bit = (data[index >> 3] >> (index & 7)) & 1;
            index++;
            return bit;
        }

        private int readUnsignedInt(int numBits) {
            int value = 0;
            for (int position = 0; position < numBits; position++) {
                value |= readBit() << position;
            }
            return value;
        }

        private int readSignedInt(int numBits) {
            return toSignedInt(readUnsignedInt(numBits), numBits);
        }
    }
}
