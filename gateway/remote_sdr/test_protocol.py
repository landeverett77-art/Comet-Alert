import unittest

from protocol import DeviceCapabilities, ProtocolError, validate_client_message


class ReceiveOnlyProtocolTests(unittest.TestCase):
    def setUp(self):
        self.caps = DeviceCapabilities(
            "rtl-01", 24_000_000, 1_766_000_000,
            (1_024_000, 2_048_000), ("AM", "NFM", "WFM"), 8192
        )
        self.devices = {"rtl-01": self.caps}
        self.allowed = {"rtl-01"}

    def test_valid_receive_tune(self):
        kind, command = validate_client_message({
            "type": "rx.tune", "deviceId": "rtl-01", "band": "FM",
            "frequencyHz": 100_100_000, "sampleRateHz": 2_048_000,
            "modulation": "WFM", "bandwidthHz": 180_000
        }, self.devices, self.allowed)
        self.assertEqual(kind, "rx.tune")
        self.assertEqual(command["frequencyHz"], 100_100_000)

    def test_transmit_and_unknown_commands_rejected(self):
        for kind in ("tx.start", "ptt", "transmit", "anything.else"):
            with self.subTest(kind=kind), self.assertRaises(ProtocolError):
                validate_client_message({"type": kind}, self.devices, self.allowed)

    def test_device_access_is_scoped(self):
        message = {"type": "rx.start", "deviceId": "rtl-01"}
        with self.assertRaises(ProtocolError):
            validate_client_message(message, self.devices, set())

    def test_frequency_and_modulation_are_checked_server_side(self):
        base = {"type": "rx.tune", "deviceId": "rtl-01", "band": "FM",
                "frequencyHz": 100_100_000, "sampleRateHz": 2_048_000,
                "modulation": "WFM"}
        for update in ({"frequencyHz": 10}, {"modulation": "USB"},
                       {"sampleRateHz": 12345}, {"band": "EF"}):
            with self.subTest(update=update), self.assertRaises(ProtocolError):
                validate_client_message({**base, **update}, self.devices, self.allowed)

    def test_non_finite_gain_rejected(self):
        base = {"type": "rx.tune", "deviceId": "rtl-01", "band": "FM",
                "frequencyHz": 100_100_000, "sampleRateHz": 2_048_000,
                "modulation": "WFM", "gainDb": float("nan")}
        with self.assertRaises(ProtocolError):
            validate_client_message(base, self.devices, self.allowed)


if __name__ == "__main__":
    unittest.main()
