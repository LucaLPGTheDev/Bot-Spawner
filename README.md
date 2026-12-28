# ReqBots

Paper 1.21.11 plugin that uses Citizens NPCs for local server-side bot formations and team fights.

## Requirements
- Java 21
- Paper 1.21.11
- Citizens 2.0.37 or compatible

## Build
The GitHub Actions workflow generates 100,000 unique NPC display names into `src/main/resources/names.txt` before packaging.

Locally:
```bash
python3 tools/generate_names.py
mvn -B package
```

Install the resulting `target/ReqBots-2.0.jar` and Citizens on your Paper server.

## Commands
- `/bot spawn <amount> <square|circle|triangle> [Team:Blue]`
- `/bot spawn <name> [Team:Blue]`
- `/bot random [amount]`
- `/bot fight <player|false> <TeamA> <TeamB>`
- `/bot stop`
- `/bot kill <name|all|team:Blue>`
- `/bot list`
- `/bot reload`

The configured `max-bots` defaults to 200. Increase it cautiously: large NPC counts can cause significant server performance impact.
