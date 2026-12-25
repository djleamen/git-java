"""
End-to-end tests that compare this implementation with real Git.

Needs git, Java 21 and Maven. Run with ``python3 -m unittest discover tests``.
"""

import http.server
import os
import shutil
import subprocess
import tempfile
import threading
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ENV = {
    **os.environ, "LC_ALL": "C.UTF-8", "GIT_CONFIG_GLOBAL": os.devnull,
    "GIT_CONFIG_NOSYSTEM": "1",
    "GIT_AUTHOR_NAME": "Ada", "GIT_AUTHOR_EMAIL": "ada@example.com",
    "GIT_COMMITTER_NAME": "Grace", "GIT_COMMITTER_EMAIL": "grace@example.com",
}


class GitHttpHandler(http.server.BaseHTTPRequestHandler):
    """Serves repositories through Git's own ``http-backend`` CGI program."""

    def log_message(self, *args):
        pass

    def handle_request(self):
        path, _, query = self.path.partition("?")
        length = int(self.headers.get("Content-Length") or 0)
        output = subprocess.run(
            ["git", "http-backend"], input=self.rfile.read(length), capture_output=True,
            env={**ENV, "GIT_PROJECT_ROOT": self.server.root, "GIT_HTTP_EXPORT_ALL": "1",
                 "PATH_INFO": path, "QUERY_STRING": query, "REQUEST_METHOD": self.command,
                 "CONTENT_TYPE": self.headers.get("Content-Type", ""),
                 "CONTENT_LENGTH": str(length)}).stdout
        head, _, body = output.partition(b"\r\n\r\n")
        headers = dict(line.split(": ", 1) for line in head.decode().split("\r\n"))
        self.send_response(int(headers.pop("Status", "200")[:3]))
        for name, value in headers.items():
            self.send_header(name, value)
        self.end_headers()
        self.wfile.write(body)

    do_GET = do_POST = handle_request


class GitTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = Path(tempfile.mkdtemp())
        cls.addClassCleanup(shutil.rmtree, cls.tmp)
        subprocess.run(["mvn", "-q", "-B", "package", f"-Ddir={cls.tmp}"], cwd=ROOT, check=True)
        cls.jar = cls.tmp / "codecrafters-git.jar"
        cls.repo = cls.tmp / "repo"
        cls.build_repo()

        subprocess.run(["git", "clone", "-q", "--bare", cls.repo, cls.tmp / "srv" / "r.git"],
                       env=ENV, check=True)
        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), GitHttpHandler)
        server.root = str(cls.tmp / "srv")
        threading.Thread(target=server.serve_forever, daemon=True).start()
        cls.addClassCleanup(server.server_close)
        cls.addClassCleanup(server.shutdown)
        cls.url = f"http://127.0.0.1:{server.server_port}/r.git"

    @classmethod
    def build_repo(cls):
        """Create a repository whose files and history cover the awkward cases."""
        repo = cls.repo
        (repo / "foo").mkdir(parents=True)
        (repo / "foo" / "a").write_text("x")
        (repo / "foo.txt").write_text("sorts before foo/")
        (repo / "foo-bar").write_text("so does this")
        (repo / "empty").write_text("")
        (repo / "bin").write_bytes(bytes(range(256)))
        (repo / "é.txt").write_text("é")
        (repo / "run.sh").write_text("#!/bin/sh\n")
        (repo / "run.sh").chmod(0o755)
        (repo / "link").symlink_to("foo/a")
        (repo / "big.txt").write_text("".join(f"{i}\n" for i in range(5000)))
        cls.git("init", "-q", "-b", "trunk")
        cls.git("add", "-A")
        cls.git("commit", "-qm", "first")
        for i in range(5):  # similar versions of a large file are stored as deltas
            with (repo / "big.txt").open("a") as f:
                f.write(f"line {i}\n")
            cls.git("commit", "-qam", f"change {i}")
        cls.git("tag", "-a", "v1", "-m", "annotated")
        cls.git("checkout", "-qb", "main")
        cls.git("commit", "-q", "--allow-empty", "-m", "not on the default branch")
        cls.git("checkout", "-q", "trunk")
        cls.git("repack", "-adfq")

    @classmethod
    def git(cls, *args, cwd=None):
        return subprocess.run(["git", *args], cwd=cwd or cls.repo, env=ENV, check=True,
                              capture_output=True).stdout

    def mine(self, *args, cwd=None):
        return subprocess.run(["java", "-jar", self.jar, *args], cwd=cwd or self.repo, env=ENV,
                              capture_output=True)

    def rev(self, name):
        return self.git("rev-parse", name).decode().strip()

    def loose_repo(self):
        """Return a copy of the repository with every object unpacked."""
        copy = Path(tempfile.mkdtemp(dir=self.tmp)) / "loose"
        shutil.copytree(self.repo, copy, symlinks=True)
        for pack in (copy / ".git" / "objects" / "pack").glob("*.pack"):
            data = pack.read_bytes()
            for file in pack.parent.glob(pack.stem + ".*"):
                file.unlink()
            subprocess.run(["git", "unpack-objects", "-q"], input=data, cwd=copy, env=ENV,
                           check=True)
        return copy

    def test_write_tree_matches_git(self):
        self.assertEqual(self.mine("write-tree").stdout.decode().strip(), self.rev("HEAD^{tree}"))

    def test_hash_object_matches_git(self):
        self.assertEqual(self.mine("hash-object", "-w", "bin").stdout,
                         self.git("hash-object", "bin"))

    def test_reading_objects_matches_git(self):
        repo = self.loose_repo()
        for name in ("HEAD:bin", "HEAD:empty", "HEAD", "HEAD^{tree}", "v1"):
            with self.subTest(name):
                self.assertEqual(self.mine("cat-file", "-p", self.rev(name), cwd=repo).stdout,
                                 self.git("-c", "core.quotePath=off", "cat-file", "-p", name))
        tree = self.rev("HEAD^{tree}")
        self.assertEqual(self.mine("ls-tree", "--name-only", tree, cwd=repo).stdout,
                         self.git("-c", "core.quotePath=off", "ls-tree", "--name-only", tree))

    def test_commit_tree(self):
        repo = self.loose_repo()
        tree, parent = self.rev("HEAD^{tree}"), self.rev("HEAD")
        for parents in ([], [parent]):
            args = [a for p in parents for a in ("-p", p)]
            commit = self.mine("commit-tree", tree, *args, "-m", "héllo", cwd=repo)
            shown = self.git("show", "-s", "--format=%T|%P|%an <%ae>|%cn <%ce>|%B",
                             commit.stdout.decode().strip(), cwd=repo).decode().strip()
            self.assertEqual(shown, f"{tree}|{''.join(parents)}|Ada <ada@example.com>|"
                                    "Grace <grace@example.com>|héllo")
            self.git("fsck", "--strict", cwd=repo)

    def test_clone(self):
        target = self.tmp / "nested" / "clone"
        result = self.mine("clone", self.url + "/", str(target))
        self.assertEqual((result.returncode, result.stderr.decode()), (0, ""))

        self.git("fsck", "--strict", cwd=target)
        subprocess.run(["diff", "-r", "--no-dereference", "-x", ".git", self.repo, target],
                       check=True)
        self.assertTrue(os.access(target / "run.sh", os.X_OK))
        reference = self.tmp / "reference"
        self.git("clone", "-q", self.url, str(reference))
        for args in (["log", "--all", "--format=%H"], ["symbolic-ref", "HEAD"],
                     ["for-each-ref", "refs/heads", "refs/tags", "refs/remotes/origin/main"]):
            self.assertEqual(self.git(*args, cwd=target), self.git(*args, cwd=reference))
        self.git("fetch", "-q", cwd=target)

    def test_failures_exit_nonzero_and_clean_up(self):
        for args in (["cat-file", "-p", "0" * 40], ["cat-file", "-p", "abc"], ["nope"], [],
                     ["clone", self.url + "-missing", str(self.tmp / "failed")]):
            with self.subTest(args):
                result = self.mine(*args)
                self.assertEqual(result.returncode, 1)
                self.assertIn(b"fatal: ", result.stderr)
        self.assertFalse((self.tmp / "failed").exists())

    def test_clone_rejects_paths_outside_the_working_tree(self):
        blob = self.rev("HEAD:bin")
        for name in ("..", ".git"):
            with self.subTest(name):
                raw = b"100644 " + name.encode() + b"\0" + bytes.fromhex(blob)
                bad = self.tmp / f"bad{name}"
                self.git("clone", "-q", str(self.repo), str(bad))
                tree = subprocess.run(
                    ["git", "hash-object", "-t", "tree", "-w", "--stdin", "--literally"],
                    input=raw, cwd=bad, env=ENV, check=True, capture_output=True,
                ).stdout.decode().strip()
                commit = self.git("commit-tree", tree, "-m", "bad", cwd=bad).decode().strip()
                self.git("update-ref", "refs/heads/trunk", commit, cwd=bad)
                served = self.tmp / "srv" / f"bad{name}.git"
                self.git("clone", "-q", "--bare", str(bad), str(served))
                target = self.tmp / f"evil{name}"
                result = self.mine("clone", self.url.replace("r.git", served.name), str(target))
                self.assertIn(b"Unsafe file name", result.stderr)
                self.assertFalse(target.exists())


if __name__ == "__main__":
    unittest.main()
