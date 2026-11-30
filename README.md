# Unseen Companion

An invisible, AI-powered presence for **Minecraft Forge 1.20.1** that lives in your single-player chat, keeps track of what you do, and occasionally causes trouble.

When you open a single-player world, your companion "joins" without ever appearing as an entity. Each world rolls its own companion, with a name (Mothwick, Nettle, Grimsby, ...) and a starting temperament (smug, petty, deadpan, greedy, needy or chaotic). It builds up a relationship score and running jokes as you talk.

## Install

1. Install Forge 1.20.1 (any 47.x build).
2. Download [`download/unseencompanion-1.0.0.jar`](download/unseencompanion-1.0.0.jar) (use the "Download raw file" button on that page) and drop it into `mods/`.
3. Launch once, then open `config/unseencompanion-common.toml` and set `api.apiKey` to your OpenAI key. You can instead leave it empty and set the `OPENAI_API_KEY` environment variable.
4. Open a single-player world and say something in chat.

On dedicated servers the mod stays dormant on purpose. It does run if you open your single-player world to LAN.

## What it does

| Feature | How |
|---|---|
| Talks in character | Every chat message goes to it, or only messages that mention its name if you set `chat.addressMode = NAME_MENTIONED`. Tell it to "drop the character" or "be neutral" for plain answers, and ask it to come back afterwards. `/companion neutral` and `/companion character` also work. |
| Inventory questions | It looks up only what the question needs: matching stacks, equipment durability, enchantments. |
| Find stored items | Searches **loaded** chests and barrels within `awareness.storageSearchRadius` and reports where matches are. It reads saved data, so it never triggers loot generation in unopened dungeon chests. |
| Places | "Mark this as the kitchen", "what room am I in?", "how do I get back to the mine?" give a compass direction and ahead/left/right/behind. Structures are recorded as you walk into them. Nothing is scanned in unexplored chunks. |
| Speaks up | Greets you, reacts when you die, comments on newly found structures, and checks in or demands offerings every 10–25 minutes (configurable). |
| World actions | Lightning (with a cooldown, can be set to cosmetic only), taking items from your inventory or from the container you're looking at (they go to a **returnable stash**), small gifts from an allow-list (with a cooldown). |
| Builds | It writes a vanilla command plan, checks that every command parses, and names an item price based on your gear and progress. You get **[Accept] [Decline]** buttons. Haggling can lower, raise or waive the price. Nothing is paid and nothing runs until you click Accept on the **current** version of the offer. |
| Trades | Short multi-step item exchanges. All items on both sides are checked before anything moves. |

The model never accepts anything on your behalf. Accepting is a deterministic chat button: `/companion accept <id> <version>`.

## Commands

`/companion accept|decline [id]`, `/companion offer`, `/companion places`, `/companion mark <name>`, `/companion unmark <name>`, `/companion stash`, `/companion status`, `/companion neutral|character`, `/companion forget` (clears conversation history; notes and places stay)

## Config highlights (`config/unseencompanion-common.toml`)

- `api.model` (default `gpt-5-mini`), `api.reasoningEffort` (`low`; use `off` for non-reasoning models), `api.replyLength` (`SHORT`/`MEDIUM`/`LONG`), `api.maxOutputTokens`
- `actions.*` turns each world action on or off. `actions.worldActions=false` disables all of them.
- `builds.allowCommands`, `builds.commandPermissionLevel`, `builds.maxCommandsPerPlan`, `builds.blockedCommands` (op, gamemode, give, gamerule, … are blocked by default, including after `execute … run`), `builds.offerTimeoutSeconds`
- `proactive.*` controls check-ins, greetings, structure comments, death and offer reactions.

## Troubleshooting

`logs/latest.log` lines tagged `[UnseenCompanion]` show:

- the model and reasoning setting for each request
- every tool call and its result
- saved build plans with all their commands
- each command's OK/FAIL with Minecraft's feedback
- payments and trades

If your model rejects the reasoning settings, the mod logs a warning and retries without them.

Each reply can take several API calls, one per round of tool use, and they cost money on your OpenAI account.

## Building from source

Requires JDK 17.

```bash
./gradlew build                 # -> build/libs/unseencompanion-1.0.0.jar
./gradlew runGameTestServer     # automated in-game tests (see src/gametest)
```

The model-loop game tests expect a mock Responses API at `http://127.0.0.1:18080/v1` (configured in `run/config`).
