[![progress-banner](https://backend.codecrafters.io/progress/git/562e550a-5ea9-4bbd-99a0-ba7e0623f946)](https://app.codecrafters.io/users/codecrafters-bot?r=2qF)

# git-java

A small Git implementation in Java 21 with no runtime dependencies. It reads and writes the
real Git object format and can clone repositories from GitHub over HTTPS. Built for the
CodeCrafters ["Build Your Own Git"](https://codecrafters.io/challenges/git) challenge.

![Cloning a repository from GitHub and checking the result with real Git](docs/demo.png)

## Run it

You need Java 21 and Maven. `your_program.sh` builds the project and runs it. It works on the
`.git` directory of the current folder, so try it somewhere other than this repository:

```sh
alias mygit=/path/to/git-java/your_program.sh
mygit clone https://github.com/djleamen/git-java /tmp/cloned
```

## Commands

| Command | What it does |
| --- | --- |
| `init` | Creates a `.git` directory |
| `clone <url> <directory>` | Clones a repository over HTTP or HTTPS |
| `cat-file -p <hash>` | Prints an object |
| `hash-object -w <file>` | Stores a file as a blob |
| `ls-tree [--name-only] <hash>` | Lists a tree |
| `write-tree` | Stores the current directory as a tree |
| `commit-tree <tree> [-p <parent>]... -m <message>` | Creates a commit |

`commit-tree` takes the author and committer from the `GIT_AUTHOR_NAME`, `GIT_AUTHOR_EMAIL`,
`GIT_COMMITTER_NAME` and `GIT_COMMITTER_EMAIL` environment variables.

## How a clone works

```mermaid
flowchart LR
    refs["NetworkUtils<br>list the remote's refs"] --> fetch["NetworkUtils<br>download a packfile"]
    fetch --> unpack["PackfileParser<br>apply deltas"]
    unpack --> store["GitObjectUtils<br>write loose objects"]
    store --> checkout["GitObjectUtils<br>check out files"]
```

A packfile stores many objects as deltas, which are instructions for building an object from a
similar one. `PackfileParser` verifies the pack's checksum, then rebuilds each delta once the
object it is based on is available.

## Tests

The tests compare results with real Git, including a clone from a local HTTP server. They need
Git, Python 3, Java 21 and Maven:

```sh
python3 -m unittest discover tests
```

## Limitations

- There is no index. `write-tree` stores every file in the directory, including ignored ones, and
  real Git shows every file as changed after a clone until you run `git reset`.
- Only loose objects can be read, so `cat-file` and `ls-tree` can't see objects that real Git has
  packed.
- `clone` doesn't support authentication, SSH or submodules.
