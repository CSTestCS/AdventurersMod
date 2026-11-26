# Adventurers (NeoForge, Minecraft 26.3)

Player-like people who already live in your world. Each adventurer has one life, a personality, a voice, skills,
dreams, tastes, friends, rivals and enemies, memories, and their own (often incomplete) knowledge of the world.
They talk using a context-sensitive dialogue composer, and they use the same physical rules a player does.

Built against **NeoForge 26.3.0.118** (Java 25). Install the jar on both client and server: the server holds all the
logic, and the client only adds the player-model renderer.

## What you'll find in a world
- **Settlements** in some villages: farmers, guards, builders, merchants and others, each with a bed, a stocked home
  chest, and existing relationships with their neighbours (friends, family, rivals).
- **Homesteads**: established loners whose house is already standing, built in their own chosen block palette.
- **Wild parties**: hungry hunters out looking for food, travelling merchants, wandering explorers, **bandit gangs**,
  and **expedition crews** camped near structures they've heard rumours about.

None of these are scripted events. A gang shakes you down when its leader is greedy enough and thinks the gang
outmatches you. A crew reaches a structure, and each member argues for going in or turning back based on their own
knowledge, gear, health and temperament. The weighted vote decides what they do, and the decision can go either way.

## Behaviour
- **Utility AI with hysteresis.** Survival (flee or fight, from personality and perceived strength) comes before
  eating, sleeping, commitments (your tasks, their group), work, dreams, curiosity, and social life. Long-term
  pursuits get deferred when interrupted; ones that keep failing lose priority and are eventually given up.
- **Player rules.** Blocks are broken with real tool/hardness timing and placed only within reach (4.5) and with line
  of sight to a supporting face. Materials come out of their inventory. Chests are opened within reach. Attacks
  respect weapon cooldowns, bows are charged, and food is eaten.
- **Building from structure files** (any template id, vanilla or datapack). A palette substitution replaces a
  material **everywhere** it appears, in every shape (cobblestone → stone bricks also turns cobblestone stairs and
  slabs into stone brick ones), or not at all. Builders fetch from their chest, craft (via the game's recipes,
  setting down a crafting table when needed), strip logs, and gather. They build what they can, come back for the
  rest, and move into the house when it has a bed.
- **One life.** Deaths are permanent and recorded. Witnesses learn what killed them, friends elsewhere hear the
  news later and grieve, and the mood carries into their dialogue.

## Mod integration and learning
Everything is classified from data, so modded content works the same as vanilla: attribute modifiers for weapons
and armor, equippable slots, food components, tool rules, rarity, tags (`c:ores`, …), and recipes.
- An **unfamiliar** modded creature or block draws curiosity: they remark on it and go study it, keeping a distance
  that reflects how brave they are.
- **Danger is learned.** One or two hits from a creature, or seeing it kill someone, marks it as a threat.
- **Loot is learned.** Looting a structure teaches what that kind of structure is worth.
- **Knowledge spreads.** Conversation passes facts on as hearsay, with confidence scaled by trust in the teller.
  Once three or more people have learned something firsthand, it becomes common knowledge that newcomers start with.
- Better weapons and armor (modded or not) are equipped automatically and commented on.

## Talking to adventurers
Right-click an adventurer to open a conversation screen (the vanilla server dialog). It shows their words, a
free-text box ("Say something"), and choices: *Who are you? · Heard any news? · What are you up to? · I need your
help… · Let's trade · Give held item · Goodbye*. Typed chat while facing an adventurer is understood too. They
recognise greetings, introductions ("my name is…"), questions about things they might know ("are creepers
dangerous?", "tell me about Mara"), requests, compliments, insults, and threats, and respond from their own
perspective.

**Tasks** (follow, wait, guard, gather wood, quarry stone, mine ore, hunt, farm, build a house, scout). The adventurer
decides whether to accept based on your relationship, their temperament, the risk, and sometimes payment. While
working on a task they **keep the surrounding chunks loaded** (`tasks.chunkRadius`), so they carry on when you leave.
When they finish, they bring you the results.

## The dialogue engine (`com.adventurersmod.dialogue`)
This is a genre-neutral implementation of the composition spec, with no Minecraft imports:
- **Meaning first.** Referents and propositions carry their epistemic status (firsthand, reported, inferred,
  cultural, plus a confidence).
- **Discourse planner.** Data-driven strategies are trees of moves with rhetorical relations. Generic operators
  (greeting, reaction, awareness check, elaboration, aside, farewell) and reordering produce plans that differ in
  structure. Plans are scored for style, length, novelty, and social fit, then chosen with seeded, controlled
  variation.
- **Recursive realizer.** Constructions are composed of lexical items (with recursive tokens), clauses, noun
  phrases, hedges and evidentials tied to real certainty, aggregated child moves, and sentence breaks.
- **English pack.** Predicate frames feed agreement, tense and aspect, modals, negation, question inversion,
  wh-questions, imperatives, infinitives, contractions, and reference choice (pronoun, name, introduction,
  definite, indefinite, generic, possessive).
- **Validator.** It checks coverage, epistemic honesty, contradictions, pronoun antecedents, linguistic form,
  character register, repetition, and length, then does a bounded repair before falling back to a deliberate,
  safe line.
- **Explicit effects.** Results carry structured effects (disclose, propose, promise…) that the game applies.

Content lives in `src/main/resources/dialogue/`. Datapacks can add or override any of it under
`data/<namespace>/adventurers_dialogue/*.json` (reloaded with `/reload`).

## Commands (`/adventurers …`, op level 2)
`spawn [archetype]`, `group <settlement|crew|bandits|hunters|merchant|homestead|explorer|wanderer>`,
`list`, `inspect [name]` (persona, needs, current activity and why, dreams, relationships),
`lore [name]`, `trace [name]` (last dialogue plan, chosen constructions, rejected attempts, trace),
`tracemode <true|false>`, `preview <goal> [count]` (seeded variations, with their structures listed),
`dream <name> <template>`, `lint` (content diagnostics), `chronicle` (deaths, common knowledge).

## Config (`config/adventurers-startup.toml`)
Settlement and wild-group chances, a cap on loaded adventurers, chat radius, overhearing adventurer conversations,
the task chunk-loading radius, and whether adventurers may change blocks.

## Building from source
```bash
./gradlew build
```
This needs JDK 25; the jar is written to `build/libs/`. `./gradlew test` runs the dialogue engine tests:
structural variety, character differentiation, hedged hearsay, no claims without knowledge, greeting omission,
repetition avoidance, determinism, and every goal realizing for contrasting personalities.

## Known limitations
- Container access uses the vanilla `Container` interface. Modded inventories exposed only through NeoForge's
  transfer capability aren't used yet.
- Fishing is simulated (time at water with a rod), not real bobber physics. Adventurers recognise and value mounts,
  but don't ride them yet.
- Builders gather wood, stone, dirt and sand themselves. Other materials (such as stone bricks) must already be
  owned, which established adventurers usually are. Otherwise they leave gaps and resume later.
- Only an English language pack is included; the architecture supports others.
