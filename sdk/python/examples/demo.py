import asyncio
import os

from agent_sdk import AgentSdk


async def main():
    sdk = AgentSdk()
    try:
        await sdk.init_control(
            service_endpoint=os.getenv("ACN_SERVICE_ENDPOINT", ""),
            channel=os.getenv("ACN_CHANNEL", "sms"),
            host=os.getenv("ACN_RUNTIME_HOST", ""),
            port=int(os.getenv("ACN_RUNTIME_PORT", "0")),
        )
        p = sdk.local_profile or await sdk.apply_identity(
            "lab",
            "rm520-dog",
            "robot dog",
            {"region": "lab", "os": "Linux", "version": "1"},
        )
        print("IDM", p.agent_id, "VC0 bytes", len(str(p.identity_vc)), flush=True)
        a = await sdk.get_network_ability(p.agent_id)
        print("VC1", a.abilities, len(str(a.ability_vc)), flush=True)
        if (
            os.getenv("ACN_SERVICE_ENDPOINT")
            and sdk.agent_lifecycle_state.name == "IDENTITY_READY"
        ):
            print(
                "publish",
                await sdk.register_capabilities(
                    p.agent_id, 1, credentials=[a.ability_vc]
                ),
                flush=True,
            )
        if sdk.agent_lifecycle_state.name == "CARD_PUBLISHED":
            print(
                "discover",
                await sdk.discover_agents(p.agent_id, "robot dog patrol", ["patrol"]),
            )
    finally:
        await sdk.close()


asyncio.run(main())
