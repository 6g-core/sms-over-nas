"""Control-only extension for the external AgentSdk class."""

import asyncio


class SmsControlMixin:
    async def init_control(self, *, channel: str = "http", host: str = "", port: int = 0, service_endpoint: str = "") -> None:
        """Start just the Agent control channel. Full init() retains HTTP + MASQUE."""
        if self._state != "NEW":
            raise RuntimeError("SDK already initialized")
        if channel == "http":
            if not host or not 0 < port < 65536:
                raise ValueError("AgentRuntime host and port required")
            from .sdk import HttpRuntimeTransport
            runtime = self._runtime_factory(host, port)
            endpoint = (host, port, HttpRuntimeTransport.select_ue_agent_ip(await runtime.get_ue_info()))
        elif channel == "sms":
            from .sms_nas import SmsRuntimeTransport
            runtime = SmsRuntimeTransport()
            endpoint = (runtime.state_host, 16002, "sms")
        else:
            raise ValueError("channel must be http or sms")
        try:
            restored = self._agent_state_store.load(*endpoint)
        except BaseException:
            await runtime.close()
            raise
        self._runtime = runtime
        self._service_endpoint = service_endpoint
        self._control_endpoint = endpoint
        self._profile = restored.profile
        self._agent_lifecycle_state = restored.state
        self._identity_application_context = restored.identity_application
        self._agent_card_context = restored.agent_card
        self._state = "READY"

    async def exchange_acn_nas(self, plain_nas: bytes) -> bytes:
        """Exchange a supported ACN plain NAS PDU using the selected SMS control channel."""
        self._require_ready()
        from .sms_nas import SmsRuntimeTransport
        if not isinstance(self._runtime, SmsRuntimeTransport):
            raise RuntimeError("ACN wire exchange requires the SMS control channel")
        return await asyncio.to_thread(self._runtime.exchange, bytes(plain_nas))

    def _state_endpoint(self):
        if self._config is not None:
            return self._config.agent_runtime_ip, self._config.agent_runtime_port, self._config.agent_tun_ip
        if hasattr(self, "_control_endpoint"):
            return self._control_endpoint
        from .sdk import AgentSdkError, ErrorCode
        raise AgentSdkError(ErrorCode.SDK_NOT_INITIALIZED, "Control channel unavailable")
