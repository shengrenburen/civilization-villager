---
name: Bug report
about: Something behaved wrong in game or in the inference service
title: '[bug] '
labels: bug
assignees: ''
---

## What happened

<!-- One paragraph. What did you expect, what happened instead? -->

## Reproduction

1.
2.
3.

**Seed / `/civ` output** (most oddities are reproducible because every villager has a deterministic RNG stream):

```
/civ status
```

```
/civ inspect <villager>
```

## Environment

| | |
|---|---|
| Minecraft | 1.21.1 |
| Fabric loader | |
| Fabric API | |
| Mod version | 0.1.0-phase0 |
| Java | |
| OS + locale | |
| Repo path contains non-ASCII chars? | yes / no |
| Inference backend | none / echo / ollama / llama.cpp |
| `aiEnabled` | true / false |

## Logs

```
<paste logs/latest.log lines, ideally the stack trace>
```

## Checklist

- [ ] I reproduced it with `aiEnabled=false` as well
- [ ] I am not running another villager-AI mod concurrently
- [ ] I checked the three known issues in the README
