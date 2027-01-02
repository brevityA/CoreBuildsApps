#!/usr/bin/env python3
"""The page the launcher's phone link serves (launcher/app/src/main/assets/phone/index.html).

Its cipher is written out in the page, as a browser offers none on plain http. The same RFC 8439
vectors are checked against the TV's side in PhoneLinkTest.kt, so the two must agree.

Run: `python3 tests/test_launcher_phone.py`
"""
import json
import re
import shutil
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PAGE = ROOT / "launcher/app/src/main/assets/phone/index.html"
SRC = ROOT / "launcher/app/src/main/java/tv/corebuilds/launcher"

CHECKS = r"""
const hex=s=>Uint8Array.from(s.replace(/\s/g,"").match(/../g)||[],h=>parseInt(h,16)),un=b=>Buffer.from(b).toString("hex"),out={};
const pk=hex("85d6be7857556d337f4452fe42d506a80103808afb0db2fd4abff6af4149f51b");
out.poly=un(poly(pk,bytes("Cryptographic Forum Research Group")));
// RFC 8439 A.3, the sums that carry past 2^130-5.
const two=hex("02"+"00".repeat(31));
out.wrap=un(poly(two,hex("ff".repeat(16))));
out.wrap2=un(poly(hex("02"+"00".repeat(15)+"ff".repeat(16)),hex("02"+"00".repeat(15))));
out.wrap3=un(poly(hex("01"+"00".repeat(31)),hex("ff".repeat(16)+"f0"+"ff".repeat(15)+"11"+"00".repeat(15))));
out.zero=un(poly(two,hex("fdffffffffffffffffffffffffffffff")));
const key=hex("808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f"),nonce=hex("070000004041424344454647"),aad=hex("50515253c0c1c2c3c4c5c6c7");
const text=bytes("Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it.");
const s=seal(key,aad,text,nonce);out.aead=un(s);out.back=Buffer.from(open(key,aad,s)).toString();
const bad=s.slice();bad[20]^=1;out.bad=open(key,aad,bad);out.way=open(key,TO_TV,s);
const crypt=require("crypto");out.agree=true;
for(const n of[0,1,15,16,17,63,64,65,1000,200003]){
  const k=crypt.randomBytes(32),v=crypt.randomBytes(12),p=crypt.randomBytes(n),c=crypt.createCipheriv("chacha20-poly1305",k,v,{authTagLength:16});
  c.setAAD(TO_TV,{plaintextLength:n});const want=Buffer.concat([v,c.update(p),c.final(),c.getAuthTag()]);
  if(Buffer.compare(want,Buffer.from(seal(new Uint8Array(k),TO_TV,new Uint8Array(p),new Uint8Array(v)))))out.agree="differs at "+n;
}
console.log(JSON.stringify(out));
"""


class PhonePageTest(unittest.TestCase):
    page = PAGE.read_text(encoding="utf-8")

    @unittest.skipUnless(shutil.which("node"), "needs node")
    def test_the_pages_cipher_is_the_standard_one(self):
        script = re.search(r"<script>(.*)</script>", self.page, re.S)[1]
        # The cipher alone; what follows needs a browser.
        code = script.split("// ---- the TV")[0].replace("__WORDS__", "{}") + CHECKS
        r = subprocess.run(["node", "-"], input=code, capture_output=True, text=True, encoding="utf-8", timeout=60)
        self.assertEqual(r.returncode, 0, r.stderr)
        out = json.loads(r.stdout)
        self.assertEqual(out["poly"], "a8061dc1305136c6c22b8baf0c0127a9")
        self.assertEqual(out["wrap"], "03" + "00" * 15)
        self.assertEqual(out["wrap2"], "03" + "00" * 15)
        self.assertEqual(out["wrap3"], "05" + "00" * 15)
        self.assertEqual(out["zero"], "fa" + "ff" * 15)
        self.assertTrue(out["aead"].startswith("070000004041424344454647d31a8d34648e60db7b86afbc53ef7ec2"))
        self.assertTrue(out["aead"].endswith("1ae10b594f09e26a7e902ecbd0600691"))
        self.assertTrue(out["back"].startswith("Ladies and Gentlemen"))
        self.assertIsNone(out["bad"])
        self.assertIsNone(out["way"])
        self.assertIs(out["agree"], True)

    def test_the_page_loads_nothing_from_anywhere(self):
        self.assertEqual(re.findall(r"""(?:src|href|action)\s*=\s*["']?(?:https?:)?//""", self.page), [])
        self.assertEqual(set(re.findall(r"https?://[^\s\"']+", self.page)), {"http://www.w3.org/2000/svg"})
        self.assertEqual(re.findall(r'fetch\("([^"]*)"', self.page), ["/c"])
        # Names of apps and rows are put in as text, never as markup.
        for risky in ("innerHTML", "outerHTML", "insertAdjacentHTML", "document.write", "eval(", "localStorage", "sessionStorage", "document.cookie"):
            self.assertNotIn(risky, self.page)

    def test_every_word_the_page_uses_is_sent(self):
        link = (SRC / "PhoneLink.kt").read_text(encoding="utf-8")
        sent = set(re.findall(r'"(\w+)" to R\.string\.phone_', link))
        used = set(re.findall(r'data-[wl]="(\w+)"', self.page)) | set(re.findall(r"\bW\.(\w+)", self.page)) | set(re.findall(r':"(why\w+)"', self.page))
        self.assertEqual(used - sent, set())
        self.assertEqual(sent - used, set())
        keys = {k.lower() for k in re.findall(r"\b([A-Z]+)\(KeyEvent\.KEYCODE", (SRC / "PhoneInput.kt").read_text(encoding="utf-8"))}
        self.assertEqual(set(re.findall(r'data-(?:key|hold)="(\w+)"', self.page)), keys)


if __name__ == "__main__":
    unittest.main()
