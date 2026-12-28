#!/usr/bin/env python3
"""
SenviaOS v1.7.4 — Zero-False-Positive 10-Pass Static Kotlin Semantic, String-Template & Type-Signature Compiler Auditor.
Preserves `${...}` and `$ident` expressions inside Kotlin string templates so expressions inside `"..."` and triple-quoted
strings are audited identically to normal code while blanking literal prose.
"""
import glob
import os
import re
import sys

KIT_DIR = sys.argv[1] if len(sys.argv) > 1 else os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAVA_ROOT = os.path.join(KIT_DIR, "SenviaShellApp/app/src/main/java")
kt_files = sorted(glob.glob(os.path.join(JAVA_ROOT, "**/*.kt"), recursive=True))
if not kt_files:
    print(f"FATAL: No .kt files found under {JAVA_ROOT}")
    sys.exit(2)


def strip_comments_and_strings_keep_templates(code: str) -> str:
    """Blanks comments and string literal text while preserving `${...}` expressions and exact line numbers."""
    out = []
    i = 0
    n = len(code)

    def parse_string(start_idx: int, triple: bool):
        delim = '"""' if triple else '"'
        dlen = 3 if triple else 1
        k = start_idx + dlen
        pieces = ['""']
        while k < n:
            if not triple and code[k] == "\\":
                k += 2
                continue
            if code[k:k+dlen] == delim:
                k += dlen
                return "".join(pieces), k
            if code[k] == "\n":
                pieces.append("\n")
                k += 1
                continue
            if code[k:k+2] == "${":
                # Extract balanced `{ ... }` expression recursively!
                b_depth = 1
                m = k + 2
                while m < n and b_depth > 0:
                    if code[m:m+2] == "//":
                        nl = code.find("\n", m)
                        m = n if nl == -1 else nl
                        continue
                    if code[m] == '"':
                        _, m = parse_string(m, code[m:m+3] == '"""')
                        continue
                    if code[m] == "{":
                        b_depth += 1
                    elif code[m] == "}":
                        b_depth -= 1
                    m += 1
                inner_expr = code[k+2:m-1]
                cleaned_inner = strip_comments_and_strings_keep_templates(inner_expr)
                pieces.append(" + (" + cleaned_inner + ") + \"\"")
                k = m
                continue
            k += 1
        return "".join(pieces), n

    while i < n:
        if code[i:i+2] == "//":
            j = code.find("\n", i)
            if j == -1:
                break
            out.append("\n")
            i = j + 1
        elif code[i:i+2] == "/*":
            j = code.find("*/", i + 2)
            if j == -1:
                break
            out.append("\n" * code[i:j+2].count("\n"))
            i = j + 2
        elif code[i:i+3] == '"""':
            seg, i = parse_string(i, triple=True)
            out.append(seg)
        elif code[i] == '"':
            seg, i = parse_string(i, triple=False)
            out.append(seg)
        elif code[i] == "'":
            j = i + 1
            while j < n and code[j] != "'" and code[j] != "\n":
                if code[j] == "\\":
                    j += 2
                else:
                    j += 1
            out.append("''")
            i = j + 1 if j < n and code[j] == "'" else j
        else:
            out.append(code[i])
            i += 1
    return "".join(out)


cleaned_by_file = {p: strip_comments_and_strings_keep_templates(open(p, encoding="utf-8").read()) for p in kt_files}


def line_of_offset(text: str, pos: int) -> int:
    return text.count("\n", 0, pos) + 1


def find_matching(text: str, open_pos: int, open_ch: str, close_ch: str) -> int:
    depth = 1
    k = open_pos + 1
    n = len(text)
    while k < n and depth > 0:
        c = text[k]
        if c == open_ch:
            depth += 1
        elif c == close_ch:
            depth -= 1
        k += 1
    return k - 1 if depth == 0 else -1


def split_call_args(arg_str: str):
    parts = []
    cur = []
    dp = db = dg = 0
    for c in arg_str:
        if c == "(":
            dp += 1
        elif c == ")":
            dp = max(0, dp - 1)
        elif c == "[":
            db += 1
        elif c == "]":
            db = max(0, db - 1)
        elif c == "{":
            dg += 1
        elif c == "}":
            dg = max(0, dg - 1)
        if c == "," and dp == 0 and db == 0 and dg == 0:
            item = "".join(cur).strip()
            if item:
                parts.append(item)
            cur = []
        else:
            cur.append(c)
    tail = "".join(cur).strip()
    if tail:
        parts.append(tail)
    return parts


def split_param_decls(param_str: str):
    parts = []
    cur = []
    dp = db = dg = da = 0
    for i, c in enumerate(param_str):
        if c == "(":
            dp += 1
        elif c == ")":
            dp = max(0, dp - 1)
        elif c == "[":
            db += 1
        elif c == "]":
            db = max(0, db - 1)
        elif c == "{":
            dg += 1
        elif c == "}":
            dg = max(0, dg - 1)
        elif c == "<" and i > 0 and (param_str[i - 1].isalnum() or param_str[i - 1] == "_"):
            da += 1
        elif c == ">" and da > 0 and (i == 0 or param_str[i - 1] != "-"):
            da = max(0, da - 1)
        if c == "," and dp == 0 and db == 0 and dg == 0 and da == 0:
            item = "".join(cur).strip()
            if item:
                parts.append(item)
            cur = []
        else:
            cur.append(c)
    tail = "".join(cur).strip()
    if tail:
        parts.append(tail)
    return parts


def extract_direct_body_segments(body: str) -> str:
    chars = list(body)
    depth = 0
    for i, c in enumerate(chars):
        if c == "{":
            if depth > 0:
                chars[i] = " "
            depth += 1
        elif c == "}":
            depth = max(0, depth - 1)
            if depth > 0:
                chars[i] = " "
        else:
            if depth > 0 and c != "\n":
                chars[i] = " "
    return "".join(chars)


def blank_parens_preserving_newlines(s: str) -> str:
    chars = list(s)
    dp = 0
    for i, c in enumerate(chars):
        if c == "(":
            dp += 1
            chars[i] = " "
        elif c == ")":
            dp = max(0, dp - 1)
            chars[i] = " "
        elif dp > 0 and c != "\n":
            chars[i] = " "
    return "".join(chars)


STD_ANY_MEMBERS = {
    "toString", "hashCode", "equals", "let", "also", "apply", "run", "with",
    "takeIf", "takeUnless", "javaClass", "to",
}
ENUM_BUILTIN = {"values", "valueOf", "entries", "name", "ordinal", "compareTo"}
THROWABLE_BUILTIN = {"message", "localizedMessage", "cause", "stackTrace", "printStackTrace", "suppressed"}
MUTABLE_COLLECTION_TYPES = {
    "ArrayList", "MutableList", "MutableSet", "HashSet", "LinkedHashSet",
    "MutableMap", "HashMap", "LinkedHashMap", "MutableCollection", "ArrayDeque",
}

errors = []

file_package = {}
file_imports = {}
pkg_top_symbols = {}
symbol_to_pkgs = {}

class_kind = {}
sealed_classes = set()
class_members = {}
class_parents = {}
prop_types = {}
prop_mutability = {}
collection_elem_types = {}
fun_return_types = {}
fun_return_elem_types = {}
enum_constants = {}
fun_overloads = {}

decl_re = re.compile(
    r'(?<![.\w])((?:(?:private|internal|public|protected|data|sealed|open|abstract|enum|fun|companion)\s+)*)(class|object|interface)\s+([A-Z][A-Za-z0-9_]*)'
)
typealias_re = re.compile(r'^\s*(?:private\s+|internal\s+|public\s+)?typealias\s+([A-Z][A-Za-z0-9_]*)\b', re.M)

for path, text in cleaned_by_file.items():
    pm = re.search(r'^\s*package\s+([A-Za-z0-9_.]+)', text, re.M)
    pkg = pm.group(1) if pm else ""
    file_package[path] = pkg
    pkg_top_symbols.setdefault(pkg, set())

    explicit_imps = set()
    wild_imps = {pkg}
    for im in re.finditer(r'^\s*import\s+([A-Za-z0-9_.*]+)(?:\s+as\s+([A-Za-z0-9_]+))?', text, re.M):
        imp_path, alias = im.group(1), im.group(2)
        if imp_path.endswith(".*"):
            wild_imps.add(imp_path[:-2])
        else:
            sym = alias if alias else imp_path.split(".")[-1]
            explicit_imps.add(sym)
    file_imports[path] = (explicit_imps, wild_imps)

    for tam in typealias_re.finditer(text):
        tname = tam.group(1)
        pkg_top_symbols[pkg].add(tname)
        symbol_to_pkgs.setdefault(tname, set()).add(pkg)


def parse_fun_signature(param_str: str):
    p_decls = split_param_decls(param_str)
    params = []
    param_types = []
    min_args = 0
    has_vararg = False
    for pd in p_decls:
        if not pd:
            continue
        is_vararg = bool(re.search(r'\bvararg\s+', pd))
        if is_vararg:
            has_vararg = True
        dp = da = dg = 0
        split_eq = -1
        for idx_c, ch in enumerate(pd):
            if ch == "(":
                dp += 1
            elif ch == ")":
                dp = max(0, dp - 1)
            elif ch == "<" and idx_c > 0 and (pd[idx_c - 1].isalnum() or pd[idx_c - 1] == "_"):
                da += 1
            elif ch == ">" and da > 0 and (idx_c == 0 or pd[idx_c - 1] != "-"):
                da = max(0, da - 1)
            elif ch == "{":
                dg += 1
            elif ch == "}":
                dg = max(0, dg - 1)
            elif ch == "=" and dp == 0 and da == 0 and dg == 0:
                split_eq = idx_c
                break
        has_default = (split_eq != -1)
        left = pd[:split_eq].strip() if has_default else pd.strip()
        m_p = re.search(r'([a-zA-Z_][A-Za-z0-9_]*)\s*:\s*(.+)$', left, re.S)
        if m_p:
            pname = m_p.group(1)
            ptype = " ".join(m_p.group(2).split())
        else:
            pname = left
            ptype = "Any"
        params.append(pname)
        base_pt = ptype.split("<")[0].replace("?", "").strip()
        param_types.append(base_pt)
        if not has_default and not is_vararg:
            min_args += 1
    max_args = 999 if has_vararg else len(params)
    return {
        "min_args": min_args,
        "max_args": max_args,
        "params": params,
        "param_types": param_types,
        "sig_key": tuple(param_types),
        "has_vararg": has_vararg,
    }


def resolve_initializer_type(init_expr: str) -> str:
    """Resolves `A.B.C` or `SomeClass(...)` initializer head to probable type name."""
    s = init_expr.strip()
    if not s:
        return ""
    m_chain = re.match(r'^([A-Z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)*)', s)
    if not m_chain:
        return ""
    parts = m_chain.group(1).split(".")
    if len(parts) == 1:
        return parts[0]
    # e.g. `GroveFirstPrinciplesEncyclopedia.CurriculumTier.ALL` -> `CurriculumTier` if `ALL` is all-caps constant
    if parts[-1].isupper() or "_" in parts[-1]:
        return parts[-2]
    return parts[-1]


for path, text in cleaned_by_file.items():
    rel = os.path.relpath(path, JAVA_ROOT)
    pkg = file_package[path]
    n = len(text)

    top_level_text = extract_direct_body_segments(text)
    for tm in decl_re.finditer(top_level_text):
        tcname = tm.group(3)
        pkg_top_symbols[pkg].add(tcname)
        symbol_to_pkgs.setdefault(tcname, set()).add(pkg)

    top_no_parens = blank_parens_preserving_newlines(top_level_text)
    seen_top_props = {}
    for vm in re.finditer(r'(?:^|\n)[ \t]*(?:private\s+|internal\s+|public\s+|const\s+)*(val|var)\s+([a-zA-Z_][A-Za-z0-9_]*)\b', top_no_parens):
        pname = vm.group(2)
        ln = line_of_offset(text, vm.start(1))
        pkg_top_symbols[pkg].add(pname)
        if pname in seen_top_props:
            errors.append(f"[Pass1-DupTopProp] {rel}:{ln}: Conflicting top-level property `{pname}` (first at line {seen_top_props[pname]})")
        else:
            seen_top_props[pname] = ln

    seen_top_funs = {}
    for fm in re.finditer(r'(?:^|\n)[ \t]*(?:@[A-Za-z0-9_]+\s+)*(?:private\s+|internal\s+|public\s+|inline\s+)*fun\s+(?:<[^>]+>\s*)?(?:([A-Z][A-Za-z0-9_]*)\??\.)?([a-zA-Z_][A-Za-z0-9_]*)\s*\(', top_level_text):
        rcvr, fname = fm.group(1), fm.group(2)
        p_open = fm.end() - 1
        p_close = find_matching(text, p_open, "(", ")")
        if p_close == -1:
            continue
        ln = line_of_offset(text, fm.start())
        sig = parse_fun_signature(text[p_open+1:p_close])
        sig["lineno"] = ln
        sig["rel"] = rel
        key = (rcvr or f"pkg:{pkg}", fname, sig["sig_key"])
        if key in seen_top_funs:
            errors.append(f"[Pass1-DupTopFun] {rel}:{ln}: Conflicting top-level overload `fun {fname}({', '.join(sig['sig_key'])})` (first at line {seen_top_funs[key]})")
        else:
            seen_top_funs[key] = ln
        if rcvr:
            fun_overloads.setdefault((rcvr, fname), []).append(sig)
        else:
            pkg_top_symbols[pkg].add(fname)
            fun_overloads.setdefault((f"pkg:{pkg}", fname), []).append(sig)

    for m in decl_re.finditer(text):
        mods, kind, cname = m.group(1) or "", m.group(2), m.group(3)
        if "companion" in mods and cname == "Companion":
            continue
        is_data = "data" in mods
        is_enum = "enum" in mods
        if "sealed" in mods:
            sealed_classes.add(cname)
        class_kind[cname] = "enum" if is_enum else kind
        members = class_members.setdefault(cname, set(STD_ANY_MEMBERS))
        if is_data:
            members.add("copy")
            for c_i in range(1, 20):
                members.add(f"component{c_i}")
        if is_enum:
            members.update(ENUM_BUILTIN)
            enum_constants.setdefault(cname, set())

        idx = m.end()
        ws_skip = idx
        while ws_skip < n and text[ws_skip].isspace():
            ws_skip += 1
        if ws_skip < n and text[ws_skip] == "<":
            g_end = find_matching(text, ws_skip, "<", ">")
            if g_end != -1:
                ws_skip = g_end + 1
                while ws_skip < n and text[ws_skip].isspace():
                    ws_skip += 1

        seen_cls_props = {}
        cm_kw = re.match(r'(?:(?:private|internal|public|protected)\s+)?(?:@[A-Za-z0-9_]+\s+)*(?:constructor\s*)?\(', text[ws_skip:ws_skip+60])
        if cm_kw:
            pstart = text.find("(", ws_skip)
            pend = find_matching(text, pstart, "(", ")")
            if pend != -1:
                ctor_str = text[pstart+1:pend]
                ctor_sig = parse_fun_signature(ctor_str)
                ctor_sig["lineno"] = line_of_offset(text, m.start())
                ctor_sig["rel"] = rel
                fun_overloads.setdefault(("CTOR", cname), []).append(ctor_sig)
                for pdecl in split_param_decls(ctor_str):
                    pm_c = re.search(r'\b(val|var)\s+([a-zA-Z_][A-Za-z0-9_]*)\s*:\s*(.+?)(?=\s*=|$)', pdecl, re.S)
                    if pm_c:
                        mut, pname, ptype = pm_c.group(1), pm_c.group(2), " ".join(pm_c.group(3).split())
                        members.add(pname)
                        prop_mutability[(cname, pname)] = mut
                        seen_cls_props[pname] = line_of_offset(text, pstart)
                        base_t = ptype.split("<")[0].replace("?", "").strip()
                        prop_types[(cname, pname)] = base_t
                        gm = re.search(r'(?:List|ArrayList|MutableList|Set|MutableSet|Collection|Array)<\s*([A-Z][A-Za-z0-9_]*)\s*>', ptype)
                        if gm:
                            collection_elem_types[(cname, pname)] = gm.group(1)
                idx = pend + 1
            else:
                idx = ws_skip
        else:
            idx = ws_skip

        brace_pos = -1
        scan = idx
        paren_d = 0
        seen_colon = False
        while scan < n:
            ch = text[scan]
            if ch == "(":
                paren_d += 1
            elif ch == ")":
                paren_d = max(0, paren_d - 1)
            elif ch == ":" and paren_d == 0:
                seen_colon = True
            elif ch == "{" and paren_d == 0:
                brace_pos = scan
                break
            elif ch == "\n" and paren_d == 0:
                nxt = text[scan+1:scan+160].lstrip()
                if not (nxt.startswith("{") or nxt.startswith(":") or nxt.startswith(")") or nxt.startswith(",") or (seen_colon and nxt[:1].isupper())):
                    break
            scan += 1

        header_tail = text[idx:brace_pos if brace_pos != -1 else scan]
        if ":" in header_tail:
            sup_part = header_tail.split(":", 1)[1]
            for sm in re.finditer(r'\b([A-Z][A-Za-z0-9_]*)\b', sup_part):
                sname = sm.group(1)
                class_parents.setdefault(cname, []).append(sname)
                if sname in ("Exception", "RuntimeException", "IllegalArgumentException", "IllegalStateException", "Throwable", "IOException"):
                    members.update(THROWABLE_BUILTIN)

        if brace_pos != -1:
            body_end = find_matching(text, brace_pos, "{", "}")
            if body_end == -1:
                continue
            body = text[brace_pos+1:body_end]
            direct_body = extract_direct_body_segments(body)

            if is_enum:
                enum_head = direct_body.split(";", 1)[0]
                eh_clean = blank_parens_preserving_newlines(enum_head)
                for em in re.finditer(r'(?:^|,)\s*([A-Z][A-Za-z0-9_]*)\b', eh_clean):
                    ec = em.group(1)
                    members.add(ec)
                    enum_constants[cname].add(ec)

            for nm in decl_re.finditer(direct_body):
                members.add(nm.group(3))

            for comp_m in re.finditer(r'\bcompanion\s+object\b[^{]*\{', body):
                c_brace = brace_pos + 1 + comp_m.end() - 1
                c_end = find_matching(text, c_brace, "{", "}")
                if c_end != -1:
                    c_body = extract_direct_body_segments(text[c_brace+1:c_end])
                    c_props = blank_parens_preserving_newlines(c_body)
                    for cvm in re.finditer(r'\b(val|var)\s+([a-zA-Z_][A-Za-z0-9_]*)\b', c_props):
                        members.add(cvm.group(2))
                    for cfm in re.finditer(r'\bfun\s+(?:<[^>]+>\s*)?([a-zA-Z_][A-Za-z0-9_]*)\s*\(', c_body):
                        cfname = cfm.group(1)
                        members.add(cfname)
                        cp_open = c_brace + 1 + cfm.end() - 1
                        cp_close = find_matching(text, cp_open, "(", ")")
                        if cp_close != -1:
                            csig = parse_fun_signature(text[cp_open+1:cp_close])
                            csig["lineno"] = line_of_offset(text, cp_open)
                            csig["rel"] = rel
                            fun_overloads.setdefault((cname, cfname), []).append(csig)

            db_props_only = blank_parens_preserving_newlines(direct_body)
            for vm in re.finditer(r'\b(val|var)\s+([a-zA-Z_][A-Za-z0-9_]*)\b(?:\s*:\s*([A-Za-z0-9_<>,.? ]+?))?(?=\s*(?:=|\n|by\b|get\b|$))', db_props_only):
                mut, pname, t_decl = vm.group(1), vm.group(2), (vm.group(3) or "").strip()
                abs_pos = brace_pos + 1 + vm.start()
                ln = line_of_offset(text, abs_pos)
                if pname in seen_cls_props:
                    errors.append(f"[Pass1-DupMemberProp] {rel}:{ln}: Conflicting property declaration `{pname}` in `{cname}` (first at line {seen_cls_props[pname]})")
                else:
                    seen_cls_props[pname] = ln
                members.add(pname)
                after_slice = direct_body[vm.end():vm.end()+140]
                if mut == "var" and re.match(r'^\s*(?:=[^\n]+)?\s*\n\s*private\s+set\b', after_slice):
                    prop_mutability[(cname, pname)] = "var_private_set"
                else:
                    prop_mutability[(cname, pname)] = mut
                m_init = re.match(r'\s*=\s*([A-Z][A-Za-z0-9_.<>, ]*)', after_slice)
                t_init_raw = m_init.group(1).strip() if m_init else ""
                if t_decl:
                    gm = re.search(r'(?:List|ArrayList|MutableList|Set|MutableSet|Collection|Array)<\s*([A-Z][A-Za-z0-9_]*)\s*>', t_decl)
                    if gm:
                        collection_elem_types[(cname, pname)] = gm.group(1)
                    decl_last = t_decl.split("<")[0].replace("?", "").strip().split(".")[-1]
                    if decl_last and decl_last[0].isupper():
                        prop_types.setdefault((cname, pname), decl_last)
                if t_init_raw:
                    gm = re.search(r'(?:List|ArrayList|MutableList|Set|MutableSet|Collection|Array)<\s*([A-Z][A-Za-z0-9_]*)\s*>', t_init_raw)
                    if gm:
                        collection_elem_types.setdefault((cname, pname), gm.group(1))
                    rt = resolve_initializer_type(t_init_raw)
                    if rt:
                        prop_types.setdefault((cname, pname), rt)

            seen_cls_funs = {}
            for fm in re.finditer(r'\bfun\s+(?:<[^>]+>\s*)?(?:([A-Z][A-Za-z0-9_]*)\??\.)?([a-zA-Z_][A-Za-z0-9_]*)\s*\(', direct_body):
                ext_rcvr, fname = fm.group(1), fm.group(2)
                p_open = brace_pos + 1 + fm.end() - 1
                p_close = find_matching(text, p_open, "(", ")")
                if p_close == -1:
                    continue
                ln = line_of_offset(text, p_open)
                sig = parse_fun_signature(text[p_open+1:p_close])
                sig["lineno"] = ln
                sig["rel"] = rel
                f_key = (ext_rcvr or "", fname, sig["sig_key"])
                if f_key in seen_cls_funs:
                    errors.append(f"[Pass1-DupMemberFun] {rel}:{ln}: Conflicting overload `fun {fname}({', '.join(sig['sig_key'])})` in `{cname}` (first at line {seen_cls_funs[f_key]})")
                else:
                    seen_cls_funs[f_key] = ln
                members.add(fname)
                if not ext_rcvr:
                    fun_overloads.setdefault((cname, fname), []).append(sig)
                    ret_slice = text[p_close+1:p_close+90]
                    m_ret = re.match(r'\s*:\s*([A-Za-z0-9_<>,.? ]+?)(?=\s*(?:\{|=|\bwhere\b|\n|$))', ret_slice)
                    if m_ret:
                        rt_raw = m_ret.group(1).strip()
                        gm_r = re.search(r'(?:List|ArrayList|MutableList|Set|MutableSet|Collection|Array)<\s*([A-Z][A-Za-z0-9_]*)\s*>', rt_raw)
                        if gm_r:
                            fun_return_elem_types[(cname, fname)] = gm_r.group(1)
                        rt_base = rt_raw.split("<")[0].replace("?", "").strip().split(".")[-1]
                        if rt_base and rt_base[0].isupper() and rt_base != "Unit":
                            fun_return_types.setdefault((cname, fname), rt_base)

for (owner, fname), sigs in list(fun_overloads.items()):
    if owner in class_members:
        class_members[owner].add(fname)

# Propagate downward (super -> sub) AND upward for `sealed` smart-cast hierarchies (`when (x) { is Sub -> x.subProp }`)
for _ in range(5):
    for cname, parents in class_parents.items():
        for p in parents:
            if p in class_members:
                class_members[cname].update(class_members[p])
                if p in sealed_classes:
                    class_members[p].update(class_members[cname])
                for (oc, pn), pt in list(prop_types.items()):
                    if oc == p:
                        prop_types.setdefault((cname, pn), pt)
                for (oc, pn), pm_v in list(prop_mutability.items()):
                    if oc == p:
                        prop_mutability.setdefault((cname, pn), pm_v)
                for (oc, fn), sigs in list(fun_overloads.items()):
                    if oc == p and (cname, fn) not in fun_overloads:
                        fun_overloads[(cname, fn)] = list(sigs)

ALLOWED_EXTERNAL_PARENTS = {
    "Exception", "RuntimeException", "IllegalArgumentException",
    "IllegalStateException", "Throwable", "IOException",
}
# Note: exclude classes colliding across multiple packages (only trust unambiguous class names in Pass 8)
ambiguous_class_names = {sym for sym, pkgs in symbol_to_pkgs.items() if len(pkgs) > 1}
pure_project_classes = {
    c for c in class_members
    if c not in ambiguous_class_names
    and all((p in class_members or p in ALLOWED_EXTERNAL_PARENTS) for p in class_parents.get(c, []))
}

context_first_arg_funcs = set()
for (owner, fname), sigs in fun_overloads.items():
    if sigs and all(len(s["param_types"]) >= 1 and s["param_types"][0] in ("Context", "Activity") for s in sigs):
        context_first_arg_funcs.add((owner, fname))

ANDROID_VIEW_CLASSES = {
    "View", "TextView", "Button", "EditText", "ImageView", "ImageButton",
    "LinearLayout", "FrameLayout", "RelativeLayout", "ScrollView",
    "HorizontalScrollView", "Switch", "CheckBox", "SeekBar", "ProgressBar",
    "Space", "SurfaceView", "TextureView", "GridLayout", "TableLayout",
}
for cname, parents in class_parents.items():
    if any(p in ANDROID_VIEW_CLASSES for p in parents):
        ANDROID_VIEW_CLASSES.add(cname)

# =============================================================================
# PASSES 2, 3, 4, 5, 6, 10
# =============================================================================
NON_REPEATABLE_ANNOT_RE = re.compile(
    r'(@(?:Synchronized|Volatile|JvmStatic|JvmOverloads|Transient|Strictfp))\b\s+\1\b'
)

for path, text in cleaned_by_file.items():
    rel = os.path.relpath(path, JAVA_ROOT)
    pkg = file_package[path]
    explicit_imps, wild_imps = file_imports[path]

    for am in NON_REPEATABLE_ANNOT_RE.finditer(text):
        ln = line_of_offset(text, am.start())
        errors.append(f"[Pass3-DupAnnotation] {rel}:{ln}: Duplicate non-repeatable annotation `{am.group(1)}`")

    for wm in re.finditer(r'(?:=\s*|return\s+|\?:\s*)when\s*\(([^)]+)\)\s*\{', text):
        w_brace = wm.end() - 1
        w_end = find_matching(text, w_brace, "{", "}")
        if w_end == -1:
            continue
        w_body_direct = extract_direct_body_segments(text[w_brace+1:w_end])
        if re.search(r'(?:^|\n)\s*else\s*->', w_body_direct):
            continue
        branch_tokens = set()
        pending_lhs = []
        for wline in w_body_direct.splitlines():
            if "->" in wline:
                lhs_part, _ = wline.split("->", 1)
                full_lhs = " ".join(pending_lhs + [lhs_part])
                pending_lhs = []
                for tok in re.findall(r'\b([A-Z][A-Za-z0-9_]*)\b', full_lhs):
                    branch_tokens.add(tok)
            elif wline.strip().endswith(","):
                pending_lhs.append(wline)
            else:
                pending_lhs = []
        if not branch_tokens:
            continue
        for ename, econsts in enum_constants.items():
            if len(econsts) < 2:
                continue
            cand_tokens = branch_tokens - {ename}
            matched = cand_tokens & econsts
            if len(matched) >= 2 and cand_tokens.issubset(econsts) and matched != econsts:
                missing = sorted(econsts - matched)
                ln = line_of_offset(text, wm.start())
                errors.append(f"[Pass6-NonExhaustiveWhen] {rel}:{ln}: Non-exhaustive `when` on enum `{ename}` missing branch(es): {missing}")

    for fm in re.finditer(r'\bfun\s+(?:<[^>]+>\s*)?(?:[A-Za-z0-9_<>,.? ]+\.)?([a-zA-Z_][A-Za-z0-9_]*)\s*\(', text):
        p_open = fm.end() - 1
        p_close = find_matching(text, p_open, "(", ")")
        if p_close == -1:
            continue
        scan = p_close + 1
        n = len(text)
        dp_r = 0
        f_brace = -1
        while scan < n:
            c = text[scan]
            if c == "(":
                dp_r += 1
            elif c == ")":
                dp_r = max(0, dp_r - 1)
            elif c == "=" and dp_r == 0:
                break
            elif c == "{" and dp_r == 0:
                f_brace = scan
                break
            elif c == "\n" and dp_r == 0:
                nxt = text[scan+1:scan+60].lstrip()
                if not (nxt.startswith(":") or nxt.startswith("{") or nxt.startswith("where")):
                    break
            scan += 1
        if f_brace == -1:
            continue
        f_end = find_matching(text, f_brace, "{", "}")
        if f_end == -1:
            continue

        f_direct = extract_direct_body_segments(text[f_brace+1:f_end])
        fd_clean = blank_parens_preserving_newlines(f_direct)
        seen_locals = {}
        local_decl_offsets = {}
        for lvm in re.finditer(r'\b(?:val|var)\s+([a-zA-Z_][A-Za-z0-9_]*)\b', fd_clean):
            lv_name = lvm.group(1)
            if lv_name == "_":
                continue
            abs_off = f_brace + 1 + lvm.start()
            ln = line_of_offset(text, abs_off)
            if lv_name in seen_locals:
                errors.append(f"[Pass2-DupLocalVar] {rel}:{ln}: Conflicting local declaration `{lv_name}` in `{fm.group(1)}` (first at line {seen_locals[lv_name]})")
            else:
                seen_locals[lv_name] = ln
                local_decl_offsets[lv_name] = abs_off

        for lfm in re.finditer(r'\bfun\s+([a-zA-Z_][A-Za-z0-9_]*)\s*\(', f_direct):
            lf_name = lfm.group(1)
            lfp_open = f_brace + 1 + lfm.end() - 1
            lfp_close = find_matching(text, lfp_open, "(", ")")
            if lfp_close == -1:
                continue
            lf_sig = parse_fun_signature(text[lfp_open+1:lfp_close])
            lf_params = set(lf_sig["params"])
            lf_scan = lfp_close + 1
            while lf_scan < f_end and text[lf_scan] not in "{=":
                lf_scan += 1
            if lf_scan >= f_end:
                continue
            if text[lf_scan] == "{":
                lf_b_end = find_matching(text, lf_scan, "{", "}")
                lf_body_slice = text[lf_scan+1:lf_b_end] if lf_b_end != -1 else ""
                lf_base_off = lf_scan + 1
            else:
                nl_pos = text.find("\n", lf_scan)
                lf_body_slice = text[lf_scan+1:nl_pos if nl_pos != -1 else f_end]
                lf_base_off = lf_scan + 1
            lf_own_locals = set(re.findall(r'\b(?:val|var)\s+([a-zA-Z_][A-Za-z0-9_]*)\b', lf_body_slice))
            for lv_name, decl_off in local_decl_offsets.items():
                if decl_off > lfp_open and lv_name not in lf_params and lv_name not in lf_own_locals:
                    for ref_m in re.finditer(rf'(?<![.\w]){re.escape(lv_name)}\b', lf_body_slice):
                        ref_ln = line_of_offset(text, lf_base_off + ref_m.start())
                        decl_ln = line_of_offset(text, decl_off)
                        errors.append(
                            f"[Pass4-LocalFunForwardRef] {rel}:{ref_ln}: Local function `{lf_name}` references `{lv_name}` before its declaration at line {decl_ln}"
                        )

    for vam in re.finditer(r'\b([A-Z][A-Za-z0-9_]*)\s*\([^()]*\)\s*\.apply\s*\{', text):
        vcls = vam.group(1)
        if vcls not in ANDROID_VIEW_CLASSES:
            continue
        a_brace = vam.end() - 1
        a_end = find_matching(text, a_brace, "{", "}")
        if a_end == -1:
            continue
        a_slice = text[a_brace+1:a_end]
        for cm_call in re.finditer(r'\b([A-Z][A-Za-z0-9_]*)\.([a-zA-Z_][A-Za-z0-9_]*)\s*\(\s*this\b(?!@)', a_slice):
            own, fn = cm_call.group(1), cm_call.group(2)
            if (own, fn) in context_first_arg_funcs:
                ln = line_of_offset(text, a_brace + 1 + cm_call.start())
                errors.append(f"[Pass5-ViewApplyContextShadow] {rel}:{ln}: Inside `{vcls}.apply`, `this` is `{vcls}` (not `Context`) in `{own}.{fn}(this...)`")
        for vc_call in re.finditer(r'\b([A-Z][A-Za-z0-9_]*)\s*\(\s*this\b(?!@)\s*\)', a_slice):
            inner_v = vc_call.group(1)
            if inner_v in ANDROID_VIEW_CLASSES:
                ln = line_of_offset(text, a_brace + 1 + vc_call.start())
                errors.append(f"[Pass5-ViewApplyContextShadow] {rel}:{ln}: Inside `{vcls}.apply`, `{inner_v}(this)` passes `{vcls}` instead of `Context`")

    local_declared_types = set(m.group(3) for m in decl_re.finditer(text))
    for tam in typealias_re.finditer(text):
        local_declared_types.add(tam.group(1))
    code_wo_header = re.sub(r'^\s*(?:package|import)\s+[^\n]+', '', text, flags=re.M)
    for sym_m in re.finditer(r'(?<![.\w])([A-Z][A-Za-z0-9_]*)\b', code_wo_header):
        sym = sym_m.group(1)
        if sym in local_declared_types or sym not in symbol_to_pkgs:
            continue
        defining_pkgs = symbol_to_pkgs[sym]
        if (sym in explicit_imps) or any(dp in wild_imps for dp in defining_pkgs):
            continue
        visible_via_super = False
        for ldt in local_declared_types:
            for sup in class_parents.get(ldt, []):
                if sym in class_members.get(sup, set()):
                    visible_via_super = True
        if visible_via_super:
            continue
        ln = line_of_offset(code_wo_header, sym_m.start())
        errors.append(
            f"[Pass10-MissingImport] {rel}:{ln}: Unresolved cross-package symbol `{sym}` (defined in {sorted(defining_pkgs)}, missing import in package `{pkg}`)"
        )


# =============================================================================
# PASSES 7, 8, 9
# =============================================================================
def count_call_args(text: str, p_open: int):
    p_close = find_matching(text, p_open, "(", ")")
    if p_close == -1:
        return None
    inner = text[p_open+1:p_close].strip()
    args = split_call_args(inner) if inner else []
    arg_count = len(args)
    named = set()
    has_spread = False
    for a in args:
        a_str = a.strip()
        if a_str.startswith("*"):
            has_spread = True
        nm = re.match(r'^([a-zA-Z_][A-Za-z0-9_]*)\s*=(?!=)', a_str)
        if nm:
            named.add(nm.group(1))
    k = p_close + 1
    n = len(text)
    while k < n and text[k] in " \t":
        k += 1
    has_trailing_lambda = (k < n and text[k] == "{")
    return arg_count, has_trailing_lambda, named, has_spread, p_close


for path, text in cleaned_by_file.items():
    rel = os.path.relpath(path, JAVA_ROOT)
    lines = text.splitlines()
    line_offsets = []
    acc_off = 0
    for ln_s in lines:
        line_offsets.append(acc_off)
        acc_off += len(ln_s) + 1

    class_spans = []
    for m in decl_re.finditer(text):
        mods, kind, cname = m.group(1) or "", m.group(2), m.group(3)
        if "companion" in mods and cname == "Companion":
            continue
        scan = m.end()
        n = len(text)
        dp_s = 0
        b_open = -1
        while scan < n:
            ch = text[scan]
            if ch == "(":
                dp_s += 1
            elif ch == ")":
                dp_s = max(0, dp_s - 1)
            elif ch == "{" and dp_s == 0:
                b_open = scan
                break
            elif ch == "\n" and dp_s == 0:
                nxt = text[scan+1:scan+160].lstrip()
                if not (nxt.startswith("{") or nxt.startswith(":") or nxt.startswith(")") or nxt.startswith(",")):
                    break
            scan += 1
        if b_open != -1:
            b_close = find_matching(text, b_open, "{", "}")
            if b_close != -1:
                class_spans.append((m.start(), b_close, cname))

    def enclosing_class_at(off: int):
        best = None
        best_len = 10**12
        for s0, s1, cn in class_spans:
            if s0 <= off <= s1 and (s1 - s0) < best_len:
                best = cn
                best_len = s1 - s0
        return best

    var_types = {}

    for lineno, line in enumerate(lines, 1):
        line_base = line_offsets[lineno - 1]
        current_class = enclosing_class_at(line_base)

        def resolve_var_type(vname: str):
            if vname == "this":
                return None
            if vname in var_types:
                return var_types[vname]
            if current_class and (current_class, vname) in prop_types:
                return prop_types[(current_class, vname)]
            return None

        if re.search(r'^\s*(?:@[^\s]+\s+)*(?:private\s+|internal\s+|public\s+|protected\s+|override\s+|synchronized\s+)*fun\s+', line):
            var_types = {}

        for any_val in re.finditer(r'\b(?:val|var)\s+([a-z][A-Za-z0-9_]*)\b', line):
            var_types.pop(any_val.group(1), None)
            var_types.pop(any_val.group(1) + "__elem", None)

        for pm in re.finditer(r'\b([a-z][A-Za-z0-9_]*)\s*:\s*([A-Z][A-Za-z0-9_]*)\??(?![A-Za-z0-9_<.])', line):
            vname, vtype = pm.group(1), pm.group(2)
            if vtype in pure_project_classes:
                var_types[vname] = vtype

        for lm in re.finditer(r'\b([a-z][A-Za-z0-9_]*)\s*:\s*(?:List|ArrayList|MutableList|Set|Collection|Array)<\s*([A-Z][A-Za-z0-9_]*)\s*>', line):
            vname, etype = lm.group(1), lm.group(2)
            if etype in pure_project_classes:
                var_types[vname + "__elem"] = etype

        for am in re.finditer(r'\b(?:val|var)\s+([a-z][A-Za-z0-9_]*)\s*=\s*([A-Z][A-Za-z0-9_]*)\s*\(', line):
            vname, vtype = am.group(1), am.group(2)
            if vtype in class_members:
                p_idx = am.end() - 1
                d_cnt = 1
                q = p_idx + 1
                while q < len(line) and d_cnt > 0:
                    if line[q] == "(":
                        d_cnt += 1
                    elif line[q] == ")":
                        d_cnt -= 1
                    q += 1
                rest = line[q:].lstrip()
                if d_cnt == 0 and (not rest.startswith(".") or rest.startswith(".apply") or rest.startswith(".also")):
                    var_types[vname] = vtype

        def resolve_chain_owner_and_leaf(chain_str: str):
            parts = [p.strip() for p in chain_str.split(".") if p.strip()]
            if not parts:
                return None, None
            if len(parts) == 1:
                return current_class, parts[0]
            head = parts[0]
            cur_cls = head if (head[0].isupper() and head in pure_project_classes) else resolve_var_type(head)
            for mid in parts[1:-1]:
                if cur_cls and (cur_cls, mid) in prop_types:
                    cur_cls = prop_types[(cur_cls, mid)]
                else:
                    return None, None
            return cur_cls, parts[-1]

        # Multi-hop function-call return type inference: `val x = A[.b].fn(...)`
        for fcm in re.finditer(r'\b(?:val|var)\s+([a-z][A-Za-z0-9_]*)\s*=\s*([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)+)\s*\(', line):
            vname, chain_s = fcm.group(1), fcm.group(2)
            p_idx = fcm.end() - 1
            d_cnt = 1
            q = p_idx + 1
            while q < len(line) and d_cnt > 0:
                if line[q] == "(":
                    d_cnt += 1
                elif line[q] == ")":
                    d_cnt -= 1
                q += 1
            rest = line[q:].lstrip()
            next_ln_s = lines[lineno].lstrip() if lineno < len(lines) else ""
            if d_cnt != 0 or (rest.startswith((".", "?.")) and not rest.startswith((".apply", ".also"))) or (not rest and next_ln_s.startswith((".", "?.")) and not next_ln_s.startswith((".apply", ".also"))):
                continue
            oc, fn_leaf = resolve_chain_owner_and_leaf(chain_s)
            if oc and fn_leaf:
                if (oc, fn_leaf) in fun_return_types:
                    rt = fun_return_types[(oc, fn_leaf)]
                    if rt in pure_project_classes:
                        var_types[vname] = rt
                if (oc, fn_leaf) in fun_return_elem_types:
                    et = fun_return_elem_types[(oc, fn_leaf)]
                    if et in pure_project_classes:
                        var_types[vname + "__elem"] = et

        # Multi-hop property-chain type inference: `val sim = GroveSimulationHub.simulation`
        for pcm in re.finditer(r'\b(?:val|var)\s+([a-z][A-Za-z0-9_]*)\s*=\s*([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)+)\s*$', line):
            vname, chain_s = pcm.group(1), pcm.group(2)
            oc, p_leaf = resolve_chain_owner_and_leaf(chain_s)
            if oc and p_leaf:
                if (oc, p_leaf) in prop_types:
                    rt = prop_types[(oc, p_leaf)]
                    if rt in pure_project_classes:
                        var_types[vname] = rt
                if (oc, p_leaf) in collection_elem_types:
                    et = collection_elem_types[(oc, p_leaf)]
                    if et in pure_project_classes:
                        var_types[vname + "__elem"] = et

        # Multi-hop indexed / first / getOrNull element type inference: `val b = sim.volumetricCycle.basaltBoulders[bIdx]`
        for im in re.finditer(r'\b(?:val|var)\s+([a-z][A-Za-z0-9_]*)\s*=\s*([A-Za-z_][A-Za-z0-9_.]*?)(?:\s*\[|\.getOrNull\(|\.firstOrNull|\.first\()', line):
            vname, chain_s = im.group(1), im.group(2)
            if "." not in chain_s and (chain_s + "__elem") in var_types:
                var_types[vname] = var_types[chain_s + "__elem"]
            else:
                oc, coll_leaf = resolve_chain_owner_and_leaf(chain_s)
                if oc and coll_leaf and (oc, coll_leaf) in collection_elem_types:
                    et = collection_elem_types[(oc, coll_leaf)]
                    if et in pure_project_classes:
                        var_types[vname] = et

        # Multi-hop for-loop element type inference: `for (ax in GroveFirstPrinciplesEncyclopedia.PHYSICS_AXIOMS)`
        for fm in re.finditer(r'\bfor\s*\(\s*([a-z][A-Za-z0-9_]*)\s+in\s+([A-Za-z_][A-Za-z0-9_.]*)\s*\)', line):
            lvar, chain_s = fm.group(1), fm.group(2)
            var_types.pop(lvar, None)
            if "." not in chain_s and (chain_s + "__elem") in var_types:
                var_types[lvar] = var_types[chain_s + "__elem"]
            else:
                oc, coll_leaf = resolve_chain_owner_and_leaf(chain_s)
                if oc and coll_leaf and (oc, coll_leaf) in collection_elem_types:
                    et = collection_elem_types[(oc, coll_leaf)]
                    if et in pure_project_classes:
                        var_types[lvar] = et

        # Pass 12: Guard against extension-only `kotlin.math.*` functions called as static functions
        for km in re.finditer(r'kotlin\.math\.(pow|withSign|IEEErem|nextTowards|nextUp|nextDown|ulp|roundToInt|roundToLong)\s*\(', line):
            errors.append(f"[Pass12-KotlinMathExtStaticCall] {rel}:{lineno}: `kotlin.math.{km.group(1)}` is an extension function, not a static function -> {line.strip()}")

        for acc in re.finditer(r'(?<![.\w])([A-Za-z][A-Za-z0-9_]*)\??\.([a-zA-Z_][A-Za-z0-9_]*)(?:\??\.([a-zA-Z_][A-Za-z0-9_]*))?\b', line):
            root_sym, mem1, mem2 = acc.group(1), acc.group(2), acc.group(3)
            if root_sym[0].isupper():
                vtype = root_sym if (root_sym in pure_project_classes and class_kind.get(root_sym) in ("object", "enum")) else None
            else:
                vtype = resolve_var_type(root_sym)

            if vtype and vtype in pure_project_classes:
                if mem1 not in class_members[vtype]:
                    errors.append(f"[Pass8-UnresolvedMember] {rel}:{lineno}: Unresolved `{mem1}` on `{root_sym}: {vtype}` -> {line.strip()}")
                elif mem2 and (vtype, mem1) in prop_types:
                    t2 = prop_types[(vtype, mem1)]
                    if t2 in pure_project_classes and mem2 not in class_members[t2]:
                        errors.append(f"[Pass8-UnresolvedChainMember] {rel}:{lineno}: Unresolved `{mem2}` on `{root_sym}.{mem1}: {t2}` -> {line.strip()}")

            end_pos_in_line = acc.end()
            q_call = end_pos_in_line
            while q_call < len(line) and line[q_call] == " ":
                q_call += 1
            if q_call < len(line) and line[q_call] == "(":
                target_owner = None
                target_fn = None
                if mem2 is None and vtype and (vtype, mem1) in fun_overloads:
                    target_owner, target_fn = vtype, mem1
                elif mem2 is not None and vtype and (vtype, mem1) in prop_types:
                    t2 = prop_types[(vtype, mem1)]
                    if (t2, mem2) in fun_overloads:
                        target_owner, target_fn = t2, mem2
                elif mem2 is None and root_sym[0].isupper() and (root_sym, mem1) in fun_overloads:
                    target_owner, target_fn = root_sym, mem1

                if target_owner and target_fn:
                    c_info = count_call_args(text, line_base + q_call)
                    if c_info is not None:
                        arg_cnt, has_tl, named_set, has_spread, _ = c_info
                        if not has_spread:
                            sigs = fun_overloads[(target_owner, target_fn)]
                            ok_arity = False
                            for s in sigs:
                                for cand_cnt in ([arg_cnt, arg_cnt + 1] if has_tl else [arg_cnt]):
                                    if s["min_args"] <= cand_cnt <= s["max_args"]:
                                        if named_set.issubset(set(s["params"])):
                                            ok_arity = True
                                            break
                                if ok_arity:
                                    break
                            if not ok_arity:
                                exp_ranges = [(s["min_args"], s["max_args"], s["params"]) for s in sigs]
                                errors.append(
                                    f"[Pass9-CallArityMismatch] {rel}:{lineno}: Call `{target_owner}.{target_fn}(...)` passed {arg_cnt} arg(s)"
                                    f"{' + trailing lambda' if has_tl else ''}, expected {exp_ranges}"
                                )

        for asg in re.finditer(r'(?<![.\w])([a-z][A-Za-z0-9_]*)(?:\.([a-zA-Z_][A-Za-z0-9_]*))?\.([a-zA-Z_][A-Za-z0-9_]*)\s*(\*=|\+=|-=|/=|=(?!=))', line):
            root_v, mid_p, prop_n, op = asg.group(1), asg.group(2), asg.group(3), asg.group(4)
            t_owner = resolve_var_type(root_v)
            if mid_p and t_owner and (t_owner, mid_p) in prop_types:
                t_owner = prop_types[(t_owner, mid_p)]
            if not t_owner or t_owner not in pure_project_classes:
                continue
            pt = prop_types.get((t_owner, prop_n), "")
            mut = prop_mutability.get((t_owner, prop_n))
            if op in ("*=", "+=", "-=", "/=") and pt in ("FloatArray", "IntArray", "DoubleArray", "LongArray", "BooleanArray"):
                errors.append(f"[Pass7-ArrayCompoundOp] {rel}:{lineno}: Invalid `{op}` on array `{prop_n}: {pt}` -> {line.strip()}")
            if mut == "val":
                if op == "=":
                    errors.append(f"[Pass7-ValReassign] {rel}:{lineno}: `val` property `{t_owner}.{prop_n}` cannot be reassigned -> {line.strip()}")
                elif pt not in MUTABLE_COLLECTION_TYPES:
                    errors.append(f"[Pass7-ValCompoundReassign] {rel}:{lineno}: `val` property `{t_owner}.{prop_n}: {pt}` cannot be mutated with `{op}` -> {line.strip()}")
            elif mut == "var_private_set" and current_class != t_owner:
                errors.append(f"[Pass11-PrivateSetterAssign] {rel}:{lineno}: `private set` property `{t_owner}.{prop_n}` cannot be assigned from `{current_class}` -> {line.strip()}")

# Pass 13: Verify Gradle dependencies & gradle.properties AndroidX parity for any `import androidx.*`
bg_file = os.path.join(KIT_DIR, "SenviaShellApp/app/build.gradle.kts")
gp_file = os.path.join(KIT_DIR, "SenviaShellApp/gradle.properties")
if os.path.isfile(bg_file) and os.path.isfile(gp_file):
    bg_txt = open(bg_file, encoding="utf-8").read()
    gp_txt = open(gp_file, encoding="utf-8").read()
    has_androidx_core_import = any("import androidx.core." in open(p, encoding="utf-8").read() for p in kt_files)
    if has_androidx_core_import:
        if "androidx.core:core:" not in bg_txt:
            errors.append("[Pass13-GradleAndroidX] app/build.gradle.kts missing `implementation(\"androidx.core:core:...\")` required by `import androidx.core.*`")
        if not re.search(r'^android\.useAndroidX\s*=\s*true\b', gp_txt, re.M):
            errors.append("[Pass13-GradlePropsAndroidX] gradle.properties must set `android.useAndroidX=true` when `androidx.*` imports are used")

print(f"=== Kotlin 10-Pass Compiler Audit ({os.path.basename(KIT_DIR)}): {len(errors)} error(s) across {len(kt_files)} .kt files ===")
for e in errors:
    print("  ERROR:", e)
if errors:
    sys.exit(1)
