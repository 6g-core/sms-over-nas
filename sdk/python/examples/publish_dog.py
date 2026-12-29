"""Publish or extend this Agent Card with its signed lab patrol skill."""

import asyncio, json
from pathlib import Path
from agent_sdk import AgentSdk


async def main():
    sdk = AgentSdk()
    try:
        await sdk.init_control(
            channel="sms", service_endpoint="http://127.0.0.1:18791/A2A/message"
        )
        p = sdk.local_profile or await sdk.apply_identity(
            "lab",
            "rm520-dog",
            "robot dog",
            {"region": "lab", "os": "Linux", "version": "1"},
        )
        vc = json.loads(Path("state/patrol.vc").read_text())
        if (
            vc["claims"]["agent_id"] != p.agent_id
            or vc["claims"]["skill_name"] != "patrol"
        ):
            raise ValueError("obtain a patrol credential for " + p.agent_id)
        if sdk.agent_lifecycle_state.name == "CARD_PUBLISHED":
            if any(
                v["claims"].get("skill_name") == "patrol"
                for v in sdk._agent_card_context.vc_list
            ):
                print("patrol already published")
                return
            print(
                await sdk.update_capabilities(
                    p.agent_id,
                    [
                        dict(
                            update_type="add_skill",
                            skill_name="patrol",
                            reference_vc_id=vc["id"],
                        )
                    ],
                    [vc],
                )
            )
        else:
            a = await sdk.get_network_ability(p.agent_id)
            print(
                await sdk.register_capabilities(
                    p.agent_id, 1, credentials=[a.ability_vc, vc]
                )
            )
    finally:
        await sdk.close()


asyncio.run(main())
