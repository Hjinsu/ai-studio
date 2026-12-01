# AI Studio user-run Worker envelope helper (Windows PowerShell 5.1). Keep outside the repository.
# It only writes one envelope file into draftScript/ or resultScript/. It makes no network call, never
# touches requestScript/ or the database, and never adopts anything: the server ("worker run") checks
# and adopts the pair. Exit codes: 0 written, 1 refused (nothing written).
# The payload is written as canonical JSON (keys sorted by code point at every level, no whitespace
# outside strings, integers only), the exact form the server requires. Values are never changed:
# duplicate keys, fractions and invalid JSON are refused instead of rewritten.
# draft : .\worker-envelope.ps1 -RequestId <id> -Request <requestScript file> -Kind draft  -Payload <Claude output JSON>
# result: .\worker-envelope.ps1 -RequestId <id> -Request <requestScript file> -Kind result -Payload <Codex output JSON> -Draft <draftScript file>
param(
    [Parameter(Mandatory = $true)][long]$RequestId,
    [Parameter(Mandatory = $true)][string]$Request,
    [Parameter(Mandatory = $true)][ValidateSet('draft', 'result')][string]$Kind,
    [Parameter(Mandatory = $true)][string]$Payload,
    [string]$Draft
)
$ErrorActionPreference = 'Stop'
$utf8 = [Text.UTF8Encoding]::new($false, $true)
$sha256 = [Security.Cryptography.SHA256]::Create()
function Get-Sha([string]$text) {
    ([BitConverter]::ToString($sha256.ComputeHash($utf8.GetBytes($text)))).Replace('-', '').ToLowerInvariant()
}
function Fail([string]$message) { [Console]::Error.WriteLine("REFUSED: " + $message); exit 1 }

function Read-Utf8File([string]$path, [string]$label) {
    try {
        $bytes = [IO.File]::ReadAllBytes($path)
        $offset = 0
        if ($bytes.Length -ge 3 -and $bytes[0] -eq 0xEF -and $bytes[1] -eq 0xBB -and $bytes[2] -eq 0xBF) {
            $offset = 3
        }
        return $utf8.GetString($bytes, $offset, $bytes.Length - $offset)
    } catch {
        $cause = $_.Exception.GetBaseException()
        if ($cause -is [Text.DecoderFallbackException]) { Fail "$label must be valid UTF-8 (optional UTF-8 BOM)." }
        Fail ("Cannot read {0}: {1}" -f $label, $cause.Message)
    }
}

# Canonical JSON identical to the server (com.aistudio.content.command.CanonicalJson): strict JSON parse,
# object keys sorted by Unicode code point, no whitespace, integers only, strings escaped like Jackson.
if (-not ('AiStudioWorker.CanonicalJson' -as [type])) {
    Add-Type -Language CSharp -ReferencedAssemblies System.Numerics -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.Globalization;
using System.Numerics;
using System.Text;

namespace AiStudioWorker {
    public static class CanonicalJson {
        private sealed class Member {
            public string Key;
            public object Value;
        }

        public static string Write(string text) {
            Parser parser = new Parser(text);
            object root = parser.Root();
            StringBuilder output = new StringBuilder(text.Length);
            Emit(output, root);
            return output.ToString();
        }

        private static void Emit(StringBuilder o, object value) {
            if (value == null) { o.Append("null"); return; }
            if (value is bool) { o.Append((bool) value ? "true" : "false"); return; }
            if (value is BigInteger) { o.Append(((BigInteger) value).ToString(CultureInfo.InvariantCulture)); return; }
            string text = value as string;
            if (text != null) { Quote(o, text); return; }
            List<object> array = value as List<object>;
            if (array != null) {
                o.Append('[');
                for (int i = 0; i < array.Count; i++) {
                    if (i > 0) o.Append(',');
                    Emit(o, array[i]);
                }
                o.Append(']');
                return;
            }
            List<Member> members = new List<Member>((List<Member>) value);
            members.Sort(delegate (Member a, Member b) { return CodePointCompare(a.Key, b.Key); });
            o.Append('{');
            for (int i = 0; i < members.Count; i++) {
                if (i > 0) o.Append(',');
                Quote(o, members[i].Key);
                o.Append(':');
                Emit(o, members[i].Value);
            }
            o.Append('}');
        }

        private static void Quote(StringBuilder o, string s) {
            o.Append('"');
            foreach (char c in s) {
                switch (c) {
                    case '"': o.Append("\\\""); break;
                    case '\\': o.Append("\\\\"); break;
                    case '\b': o.Append("\\b"); break;
                    case '\t': o.Append("\\t"); break;
                    case '\f': o.Append("\\f"); break;
                    case '\n': o.Append("\\n"); break;
                    case '\r': o.Append("\\r"); break;
                    default:
                        if (c < 0x20) o.Append("\\u").Append(((int) c).ToString("X4", CultureInfo.InvariantCulture));
                        else o.Append(c);
                        break;
                }
            }
            o.Append('"');
        }

        private static int CodePointCompare(string a, string b) {
            int i = 0, j = 0;
            while (i < a.Length && j < b.Length) {
                int ca = char.ConvertToUtf32(a, i);
                int cb = char.ConvertToUtf32(b, j);
                if (ca != cb) return ca.CompareTo(cb);
                i += char.IsSurrogatePair(a, i) ? 2 : 1;
                j += char.IsSurrogatePair(b, j) ? 2 : 1;
            }
            return (a.Length - i).CompareTo(b.Length - j);
        }

        private sealed class Parser {
            private readonly string s;
            private int i;

            public Parser(string text) { s = text; }

            public object Root() {
                Space();
                object value = Value(0);
                Space();
                if (i != s.Length) throw Error("text after the JSON value");
                return value;
            }

            private Exception Error(string message) { return new FormatException(message + " at offset " + i); }

            private void Space() {
                while (i < s.Length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++;
            }

            private bool Word(string word) {
                if (i + word.Length <= s.Length && string.CompareOrdinal(s, i, word, 0, word.Length) == 0) {
                    i += word.Length;
                    return true;
                }
                return false;
            }

            private void Expect(char c) {
                if (i >= s.Length || s[i] != c) throw Error("expected '" + c + "'");
                i++;
            }

            private object Value(int depth) {
                if (depth > 64) throw Error("nested too deeply");
                if (i >= s.Length) throw Error("unexpected end");
                char c = s[i];
                if (c == '{') return Object(depth);
                if (c == '[') return Array(depth);
                if (c == '"') return String();
                if (c == '-' || (c >= '0' && c <= '9')) return Number();
                if (Word("true")) return true;
                if (Word("false")) return false;
                if (Word("null")) return null;
                throw Error("unexpected character");
            }

            private List<Member> Object(int depth) {
                i++;
                List<Member> members = new List<Member>();
                HashSet<string> keys = new HashSet<string>(StringComparer.Ordinal);
                Space();
                if (i < s.Length && s[i] == '}') { i++; return members; }
                while (true) {
                    Space();
                    if (i >= s.Length || s[i] != '"') throw Error("expected a key");
                    string key = String();
                    if (!keys.Add(key)) throw Error("duplicate key \"" + key + "\"");
                    Space();
                    Expect(':');
                    Space();
                    Member member = new Member();
                    member.Key = key;
                    member.Value = Value(depth + 1);
                    members.Add(member);
                    Space();
                    if (i < s.Length && s[i] == ',') { i++; continue; }
                    Expect('}');
                    return members;
                }
            }

            private List<object> Array(int depth) {
                i++;
                List<object> items = new List<object>();
                Space();
                if (i < s.Length && s[i] == ']') { i++; return items; }
                while (true) {
                    Space();
                    items.Add(Value(depth + 1));
                    Space();
                    if (i < s.Length && s[i] == ',') { i++; continue; }
                    Expect(']');
                    return items;
                }
            }

            private BigInteger Number() {
                int start = i;
                if (s[i] == '-') i++;
                if (i >= s.Length || s[i] < '0' || s[i] > '9') throw Error("invalid number");
                if (s[i] == '0') {
                    i++;
                } else {
                    while (i < s.Length && s[i] >= '0' && s[i] <= '9') i++;
                }
                if (i < s.Length && (s[i] == '.' || s[i] == 'e' || s[i] == 'E')) {
                    throw Error("only integers are allowed");
                }
                return BigInteger.Parse(s.Substring(start, i - start), CultureInfo.InvariantCulture);
            }

            private string String() {
                i++;
                StringBuilder b = new StringBuilder();
                while (true) {
                    if (i >= s.Length) throw Error("unterminated string");
                    char c = s[i++];
                    if (c == '"') break;
                    if (c < 0x20) throw Error("unescaped control character in a string");
                    if (c != '\\') { b.Append(c); continue; }
                    if (i >= s.Length) throw Error("unterminated escape");
                    char e = s[i++];
                    switch (e) {
                        case '"': b.Append('"'); break;
                        case '\\': b.Append('\\'); break;
                        case '/': b.Append('/'); break;
                        case 'b': b.Append('\b'); break;
                        case 'f': b.Append('\f'); break;
                        case 'n': b.Append('\n'); break;
                        case 'r': b.Append('\r'); break;
                        case 't': b.Append('\t'); break;
                        case 'u':
                            if (i + 4 > s.Length) throw Error("short unicode escape");
                            for (int k = 0; k < 4; k++) {
                                if (!Uri.IsHexDigit(s[i + k])) throw Error("invalid unicode escape");
                            }
                            b.Append((char) int.Parse(s.Substring(i, 4), NumberStyles.AllowHexSpecifier,
                                CultureInfo.InvariantCulture));
                            i += 4;
                            break;
                        default: throw Error("invalid escape");
                    }
                }
                string value = b.ToString();
                for (int k = 0; k < value.Length; k++) {
                    if (char.IsHighSurrogate(value[k]) && k + 1 < value.Length && char.IsLowSurrogate(value[k + 1])) {
                        k++;
                    } else if (char.IsSurrogate(value[k])) {
                        throw Error("unpaired surrogate in a string");
                    }
                }
                return value;
            }
        }
    }
}
'@
}

# No paid API fallback: the Claude/Codex runs must use the subscription login, not API keys.
foreach ($name in 'ANTHROPIC_API_KEY', 'OPENAI_API_KEY', 'CODEX_API_KEY') {
    if ([Environment]::GetEnvironmentVariable($name)) { Fail "$name is set. Unset it and rerun the CLI with the subscription login." }
}

$requestPath = (Resolve-Path -LiteralPath $Request).Path
$req = (Read-Utf8File $requestPath 'Request file') | ConvertFrom-Json
$id = $req.identity
if ($req.schemaVersion -ne 1 -or $req.type -ne 'requestScript' -or $null -eq $id -or $id.schemaVersion -ne 1) {
    Fail 'Not a schema 1 requestScript file.'
}
if ([long]$id.requestId -ne $RequestId) { Fail "Request file is for request $($id.requestId), not $RequestId." }
if ('DISCOVER', 'RESEARCH', 'SCRIPT', 'SCENES' -notcontains $id.stage) { Fail "Not a Worker stage: $($id.stage)" }
if ([long]$id.jobId -lt 1 -or [long]$id.stepId -lt 1 -or [int]$id.attempt -lt 1 -or [long]$id.epoch -lt 1) {
    Fail 'Invalid identity in the request file.'
}
$name = '{0}-{1}-{2}.json' -f $id.jobId, $id.attempt, $id.epoch
if ((Split-Path $requestPath -Leaf) -ne $name -or $req.output.draft -ne "draftScript/$name" -or $req.output.review -ne "resultScript/$name") {
    Fail 'Request file name or output paths do not match its identity (job, attempt, epoch).'
}
if ((Get-Sha ([string]$req.input)) -ne $id.inputSha256) { Fail 'Frozen input hash mismatch: the request file was changed.' }

$raw = (Read-Utf8File (Resolve-Path -LiteralPath $Payload).Path 'Payload file')
try {
    $body = [AiStudioWorker.CanonicalJson]::Write($raw)
} catch {
    $reason = if ($_.Exception.InnerException) { $_.Exception.InnerException.Message } else { $_.Exception.Message }
    Fail "Payload is not one strict JSON value ($reason). Remove code fences and commentary; use integers only."
}
$hash = Get-Sha $body
$envelope = [ordered]@{ schemaVersion = 1 }
if ($Kind -eq 'draft') {
    $envelope.type = 'draftScript'
} else {
    if (-not $Draft) { Fail '-Draft <draftScript file> is required for a result.' }
    $d = (Read-Utf8File (Resolve-Path -LiteralPath $Draft).Path 'Draft file') | ConvertFrom-Json
    if ($d.schemaVersion -ne 1 -or $d.type -ne 'draftScript') { Fail 'Not a schema 1 draftScript file.' }
    if (($d.identity | ConvertTo-Json -Compress) -ne ($id | ConvertTo-Json -Compress)) {
        Fail 'The draft belongs to another request, step, attempt or input.'
    }
    if ((Get-Sha ([string]$d.payload)) -ne $d.payloadSha256) { Fail 'The draft payload does not match its hash.' }
    $envelope.type = 'resultScript'
    $envelope.draftSha256 = $d.payloadSha256
}
$envelope.identity = $id
$envelope.payload = $body
$envelope.payloadSha256 = $hash
$folder = if ($Kind -eq 'draft') { 'draftScript' } else { 'resultScript' }
$root = Split-Path (Split-Path $requestPath -Parent) -Parent
$target = Join-Path (Join-Path $root $folder) $name
if (Test-Path -LiteralPath $target) { Fail "Already exists, not overwritten: $target" }
$temp = Join-Path (Split-Path $target -Parent) ('.envelope-' + [Guid]::NewGuid().ToString('N') + '.tmp')
try {
    [IO.File]::WriteAllText($temp, ($envelope | ConvertTo-Json -Depth 10 -Compress), $utf8)
    # Same-folder rename without -Force: atomic, and it fails instead of replacing an existing file.
    Move-Item -LiteralPath $temp -Destination $target
} catch {
    Fail "Not written: $($_.Exception.Message)"
} finally {
    if (Test-Path -LiteralPath $temp) { Remove-Item -LiteralPath $temp -Force }
}
Write-Output "$target  payloadSha256=$hash"
