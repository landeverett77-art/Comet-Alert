import unittest
from protocol import DeviceCapabilities, ProtocolError, TxForbidden, validate_command
from server import verify_token
import jwt, time

class GatewaySecurityTests(unittest.TestCase):
    def setUp(self):
        self.cap=DeviceCapabilities.from_mapping({
            "deviceId":"rtl-01","driver":"SoapyRTLSDR","hardware":"RTL2832U",
            "serial":"test","rxFrequencyRangesHz":[[24000000,1766000000]],
            "supportedSampleRatesHz":[1024000,2048000],
            "gainElements":[{"name":"TUNER","minDb":0,"maxDb":49.6,"stepDb":0.1}],
            "antennas":["RX"],"hasDcOffsetCorrection":False,"hasIqBalance":False,
            "supportedModulations":["AM","NFM","WFM"]})
        self.devices={"rtl-01":self.cap}; self.allowed={"rtl-01"}

    def test_live_capability_response_is_explicitly_receive_only(self):
        value=self.cap.as_dict()
        self.assertFalse(value["txSupported"]); self.assertTrue(value["receiveOnlyEnforced"])
        self.assertEqual(value["rxFrequencyRangesHz"],[[24000000,1766000000]])

    def test_rx_frequency_and_gain_are_bounded(self):
        _,out=validate_command({"command":"SET_CENTER_FREQ","deviceId":"rtl-01",
                                "centerFreqHz":100000000},self.devices,self.allowed)
        self.assertEqual(out["centerFreqHz"],100000000)
        with self.assertRaises(ProtocolError):
            validate_command({"command":"SET_CENTER_FREQ","deviceId":"rtl-01",
                              "centerFreqHz":1000},self.devices,self.allowed)
        with self.assertRaises(ProtocolError):
            validate_command({"command":"SET_GAIN","deviceId":"rtl-01",
                              "gainElement":"TUNER","gainDb":90},self.devices,self.allowed)

    def test_every_tx_variant_is_denied(self):
        commands=["SET_TX_FREQ","SET_TX_GAIN","START_TX_STREAM","WRITE_TX_SAMPLES",
                  "ENABLE_BIAS_TEE","SET_BIAS_TEE","ENABLE_PA","SET_PA","PTT","TX_ANYTHING"]
        for command in commands:
            with self.subTest(command=command),self.assertRaises(TxForbidden):
                validate_command({"command":command},self.devices,self.allowed)

    def test_unknown_commands_fail_closed(self):
        with self.assertRaises(ProtocolError):
            validate_command({"command":"EXEC_DRIVER","deviceId":"rtl-01"},self.devices,self.allowed)

    def test_device_allowlist_is_enforced(self):
        with self.assertRaises(ProtocolError):
            validate_command({"command":"START_RX_STREAM","deviceId":"rtl-01"},self.devices,set())

    def test_jwt_requires_rx_scope_and_expiry(self):
        key="test-secret-key-that-is-long-enough"
        now=int(time.time())
        token=jwt.encode({"iss":"issuer","aud":"audience","sub":"test-client",
                          "iat":now,"exp":now+30,"scope":"sdr:rx",
                          "device_ids":["rtl-01"]},key,algorithm="HS256")
        self.assertEqual(verify_token(token,key,"issuer","audience")["sub"],"test-client")
        bad=jwt.encode({"iss":"issuer","aud":"audience","sub":"test-client",
                        "iat":now,"exp":now+30,"scope":"sdr:tx"},key,algorithm="HS256")
        with self.assertRaises(jwt.InvalidTokenError):
            verify_token(bad,key,"issuer","audience")

if __name__=="__main__": unittest.main()
