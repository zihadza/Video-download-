#include <jni.h>
#include <string>
#include <vector>
#include <deque>
#include <memory>
#include <unordered_map>
#include <unordered_set>
#include <mutex>
#include <atomic>
#include <fcntl.h>
#include <dirent.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/socket.h>
#include <sys/select.h>
#include <sys/ioctl.h>
#include <netinet/in.h>
#include <net/if.h>
#include <arpa/inet.h>
#include <pthread.h>
#include <unistd.h>
#include <cstring>
#include <cstdio>
#include <cctype>
#include <algorithm>
#include <cstdint>

#ifndef MSG_NOSIGNAL
#define MSG_NOSIGNAL 0
#endif

namespace {

struct MappedHolder {
    const char* data = nullptr;
    size_t size = 0;
    ~MappedHolder() {
        if (data && size > 0) munmap(const_cast<char*>(data), size);
    }
};

struct Piece {
    std::shared_ptr<const std::string> strBuf;
    std::shared_ptr<const MappedHolder> mmapBuf;
    size_t offset = 0;
    size_t length = 0;
    size_t newlines = 0;
    const char* ptr() const {
        return mmapBuf ? (mmapBuf->data + offset) : (strBuf->data() + offset);
    }
};

struct Snapshot {
    std::vector<Piece> pieces;
    size_t totalBytes;
};

static size_t countNewlines(const char* data, size_t len) {
    size_t count = 0; const char* p = data; const char* end = data + len;
    while (p < end) {
        const void* found = memchr(p, '\n', static_cast<size_t>(end - p));
        if (!found) break;
        count++; p = static_cast<const char*>(found) + 1;
    }
    return count;
}

static Piece slicePiece(const Piece& p, size_t relOff, size_t sliceLen) {
    return {p.strBuf, p.mmapBuf, p.offset + relOff, sliceLen, countNewlines(p.ptr() + relOff, sliceLen)};
}

static size_t utf16ColToUtf8Byte(const std::string& line, size_t targetCol) {
    size_t i = 0, col = 0, n = line.size();
    while (i < n && col < targetCol) {
        uint8_t c = static_cast<uint8_t>(line[i]);
        size_t adv = 1, u16 = 1;
        if (c < 0x80) { adv = 1; u16 = 1; }
        else if ((c & 0xE0) == 0xC0) { adv = 2; u16 = 1; }
        else if ((c & 0xF0) == 0xE0) { adv = 3; u16 = 1; }
        else if ((c & 0xF8) == 0xF0) { adv = 4; u16 = 2; }
        if (i + adv > n) adv = n - i;
        i += adv; col += u16;
    }
    return i;
}

static size_t utf8ByteToUtf16Col(const std::string& line, size_t byteOff) {
    size_t i = 0, col = 0, lim = std::min(byteOff, line.size());
    while (i < lim) {
        uint8_t c = static_cast<uint8_t>(line[i]);
        size_t adv = 1, u16 = 1;
        if (c < 0x80) { adv = 1; u16 = 1; }
        else if ((c & 0xE0) == 0xC0) { adv = 2; u16 = 1; }
        else if ((c & 0xF0) == 0xE0) { adv = 3; u16 = 1; }
        else if ((c & 0xF8) == 0xF0) { adv = 4; u16 = 2; }
        if (i + adv > lim) adv = lim - i;
        i += adv; col += u16;
    }
    return col;
}

static uint16_t rdU16(const uint8_t* p) { return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8); }
static uint32_t rdU32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24);
}
static void appendUtf8Cp(std::string& out, uint32_t cp) {
    if (cp <= 0x7F) out.push_back(static_cast<char>(cp));
    else if (cp <= 0x7FF) { out.push_back(static_cast<char>(0xC0 | (cp >> 6))); out.push_back(static_cast<char>(0x80 | (cp & 0x3F))); }
    else if (cp <= 0xFFFF) { out.push_back(static_cast<char>(0xE0 | (cp >> 12))); out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F))); out.push_back(static_cast<char>(0x80 | (cp & 0x3F))); }
    else if (cp <= 0x10FFFF) { out.push_back(static_cast<char>(0xF0 | (cp >> 18))); out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F))); out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F))); out.push_back(static_cast<char>(0x80 | (cp & 0x3F))); }
}
static std::string xmlEsc(const std::string& in) {
    std::string o; o.reserve(in.size());
    for (char c : in) {
        if (c == '&') o.append("&amp;"); else if (c == '<') o.append("&lt;");
        else if (c == '>') o.append("&gt;"); else if (c == '"') o.append("&quot;"); else o.push_back(c);
    }
    return o;
}

static void parseStringPoolChunk(const uint8_t* d, size_t pos, size_t csize, std::vector<std::string>& out) {
    if (csize < 28) return;
    uint16_t chdr = rdU16(d + pos + 2);
    uint32_t scount = rdU32(d + pos + 8), flags = rdU32(d + pos + 16), strStart = rdU32(d + pos + 20);
    bool isUtf8 = (flags & 0x100) != 0;
    size_t offBase = pos + (chdr >= 28 ? chdr : 28);
    out.reserve(std::min<uint32_t>(scount, 65536));
    for (uint32_t i = 0; i < scount && offBase + i * 4 + 4 <= pos + csize; i++) {
        size_t sOff = pos + strStart + rdU32(d + offBase + i * 4);
        if (sOff >= pos + csize) { out.emplace_back(""); continue; }
        std::string s;
        if (isUtf8) {
            if (sOff < pos + csize) sOff += (d[sOff] & 0x80) ? 2 : 1;
            if (sOff < pos + csize) {
                uint32_t blen = d[sOff++];
                if ((blen & 0x80) && sOff < pos + csize) blen = ((blen & 0x7F) << 8) | d[sOff++];
                size_t avail = (sOff < pos + csize) ? (pos + csize - sOff) : 0;
                s.assign(reinterpret_cast<const char*>(d + sOff), std::min<size_t>(blen, avail));
            }
        } else if (sOff + 2 <= pos + csize) {
            uint32_t clen = rdU16(d + sOff); sOff += 2;
            if ((clen & 0x8000) && sOff + 2 <= pos + csize) { clen = ((clen & 0x7FFF) << 16) | rdU16(d + sOff); sOff += 2; }
            for (uint32_t j = 0; j < clen && sOff + 2 <= pos + csize; j++) {
                uint32_t c1 = rdU16(d + sOff); sOff += 2;
                if (c1 >= 0xD800 && c1 <= 0xDBFF && j + 1 < clen && sOff + 2 <= pos + csize) {
                    uint32_t c2 = rdU16(d + sOff);
                    if (c2 >= 0xDC00 && c2 <= 0xDFFF) { sOff += 2; j++; c1 = 0x10000 + (((c1 - 0xD800) << 10) | (c2 - 0xDC00)); }
                }
                appendUtf8Cp(s, c1);
            }
        }
        out.push_back(std::move(s));
    }
}

struct MappedReadOnly {
    const unsigned char* data = nullptr; size_t size = 0;
    bool map(const char* path) {
        unmap(); int fd = open(path, O_RDONLY); if (fd < 0) return false;
        struct stat st{}; if (fstat(fd, &st) != 0) { close(fd); return false; }
        size = static_cast<size_t>(st.st_size);
        if (size > 0) { void* m = mmap(nullptr, size, PROT_READ, MAP_PRIVATE, fd, 0); if (m == MAP_FAILED) { close(fd); size = 0; return false; } data = static_cast<const unsigned char*>(m); }
        close(fd); return true;
    }
    void unmap() { if (data && size > 0) munmap(const_cast<unsigned char*>(data), size); data = nullptr; size = 0; }
    ~MappedReadOnly() { unmap(); }
};

static std::unordered_map<uint32_t, std::string> parseArscTable(const std::string& xmlPath) {
    std::unordered_map<uint32_t, std::string> resMap; std::string dir = xmlPath;
    for (int up = 0; up < 3; up++) {
        size_t sl = dir.find_last_of('/'); if (sl == std::string::npos) break;
        dir = dir.substr(0, sl); MappedReadOnly arsc;
        if (!arsc.map((dir + "/resources.arsc").c_str()) || arsc.size < 12) continue;
        const uint8_t* d = arsc.data; if (rdU16(d) != 0x0002) continue;
        size_t pos = rdU16(d + 2);
        while (pos + 8 <= arsc.size) {
            uint16_t ct = rdU16(d + pos), ch = rdU16(d + pos + 2); uint32_t cs = rdU32(d + pos + 4);
            if (cs < 8 || pos + cs > arsc.size) break;
            if (ct == 0x0200 && pos + 284 <= pos + cs) {
                uint32_t pkgId = rdU32(d + pos + 8), typeOff = rdU32(d + pos + 268), keyOff = rdU32(d + pos + 276);
                std::vector<std::string> typeStrs, keyStrs;
                if (typeOff > 0 && pos + typeOff + 8 <= pos + cs) parseStringPoolChunk(d, pos + typeOff, rdU32(d + pos + typeOff + 4), typeStrs);
                if (keyOff > 0 && pos + keyOff + 8 <= pos + cs) parseStringPoolChunk(d, pos + keyOff, rdU32(d + pos + keyOff + 4), keyStrs);
                size_t sub = pos + ch;
                while (sub + 8 <= pos + cs) {
                    uint16_t st = rdU16(d + sub), sh = rdU16(d + sub + 2); uint32_t ss = rdU32(d + sub + 4);
                    if (ss < 8 || sub + ss > pos + cs) break;
                    if (st == 0x0201 && sub + 20 <= sub + ss) {
                        uint8_t typeId = d[sub + 8]; uint32_t eCount = rdU32(d + sub + 12), eStart = rdU32(d + sub + 16);
                        std::string tName = (typeId >= 1 && typeId <= typeStrs.size()) ? typeStrs[typeId - 1] : "res";
                        size_t offArr = sub + sh;
                        for (uint32_t ei = 0; ei < eCount && offArr + ei * 4 + 4 <= sub + ss; ei++) {
                            uint32_t eOff = rdU32(d + offArr + ei * 4); if (eOff == 0xFFFFFFFF) continue;
                            size_t ePos = sub + eStart + eOff;
                            if (ePos + 8 <= sub + ss) {
                                uint32_t keyIdx = rdU32(d + ePos + 4);
                                if (keyIdx < keyStrs.size()) resMap.emplace((pkgId << 24) | (static_cast<uint32_t>(typeId) << 16) | ei, "@" + tName + "/" + keyStrs[keyIdx]);
                            }
                        }
                    }
                    sub += ss;
                }
            }
            pos += cs;
        }
        if (!resMap.empty()) break;
    }
    return resMap;
}

static std::string decodeUtf16ToUtf8(const uint8_t* data, size_t len, bool bigEndian) {
    std::string out; out.reserve(len);
    size_t i = (len >= 2 && ((data[0] == 0xFF && data[1] == 0xFE) || (data[0] == 0xFE && data[1] == 0xFF))) ? 2 : 0;
    auto read16 = [&](size_t pos) -> uint16_t { return bigEndian ? ((static_cast<uint16_t>(data[pos]) << 8) | data[pos + 1]) : (static_cast<uint16_t>(data[pos]) | (static_cast<uint16_t>(data[pos + 1]) << 8)); };
    while (i + 1 < len) {
        uint32_t c1 = read16(i); i += 2;
        if (c1 >= 0xD800 && c1 <= 0xDBFF && i + 1 < len) { uint32_t c2 = read16(i); if (c2 >= 0xDC00 && c2 <= 0xDFFF) { i += 2; c1 = 0x10000 + (((c1 - 0xD800) << 10) | (c2 - 0xDC00)); } }
        appendUtf8Cp(out, c1);
    }
    return out;
}

static std::string decodeIso8859ToUtf8(const char* data, size_t len) {
    std::string out; out.reserve(len + len / 8);
    for (size_t i = 0; i < len; i++) appendUtf8Cp(out, static_cast<uint8_t>(data[i]));
    return out;
}

static std::string decodeAxmlToUtf8(const uint8_t* d, size_t len, const std::string& filePath) {
    if (len < 8 || rdU16(d) != 0x0003 || rdU16(d + 2) != 0x0008) return "";
    auto resMap = parseArscTable(filePath);
    std::vector<std::string> strs; std::vector<std::pair<std::string, std::string>> nsMap, pendingNs;
    struct Tag { std::string name; bool hasChild; }; std::vector<Tag> stack;
    std::string out = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n";
    auto getStr = [&](uint32_t idx) -> std::string { return (idx < strs.size()) ? strs[idx] : ""; };
    auto findNsPrefix = [&](const std::string& uri) -> std::string {
        for (auto it = nsMap.rbegin(); it != nsMap.rend(); ++it) if (it->second == uri && !it->first.empty()) return it->first;
        if (uri == "http://schemas.android.com/apk/res/android") return "android";
        return "";
    };
    auto indentStr = [&](size_t depth) { for (size_t k = 0; k < depth * 2; k++) out.push_back(' '); };
    size_t pos = 8;
    while (pos + 8 <= len) {
        uint16_t ctype = rdU16(d + pos); uint32_t csize = rdU32(d + pos + 4);
        if (csize < 8 || pos + csize > len) break;
        if (ctype == 0x0001) parseStringPoolChunk(d, pos, csize, strs);
        else if (ctype == 0x0100 && pos + 24 <= pos + csize) {
            std::string pfx = getStr(rdU32(d + pos + 16)), uri = getStr(rdU32(d + pos + 20));
            nsMap.push_back({pfx, uri}); pendingNs.push_back({pfx, uri});
        } else if (ctype == 0x0101 && !nsMap.empty()) nsMap.pop_back();
        else if (ctype == 0x0102 && pos + 36 <= pos + csize) {
            if (!stack.empty() && !stack.back().hasChild) { out.append(">\n"); stack.back().hasChild = true; }
            std::string ns = getStr(rdU32(d + pos + 16)), name = getStr(rdU32(d + pos + 20));
            std::string pfx = ns.empty() ? "" : findNsPrefix(ns);
            std::string qname = pfx.empty() ? name : (pfx + ":" + name);
            indentStr(stack.size()); out.push_back('<'); out.append(qname);
            for (const auto& kv : pendingNs) if (!kv.first.empty()) out.append(" xmlns:" + kv.first + "=\"" + xmlEsc(kv.second) + "\"");
            pendingNs.clear();
            uint16_t attrStart = rdU16(d + pos + 24), attrSize = rdU16(d + pos + 26), attrCount = rdU16(d + pos + 28);
            if (attrSize < 20) attrSize = 20;
            size_t aPos = pos + 16 + attrStart;
            for (uint16_t a = 0; a < attrCount && aPos + 20 <= pos + csize; a++, aPos += attrSize) {
                std::string ans = getStr(rdU32(d + aPos)), aname = getStr(rdU32(d + aPos + 4));
                if (aname.empty()) continue;
                uint32_t rawIdx = rdU32(d + aPos + 8), dval = rdU32(d + aPos + 16); uint8_t dtype = d[aPos + 15];
                std::string apfx = ans.empty() ? "" : findNsPrefix(ans);
                std::string aqname = apfx.empty() ? aname : (apfx + ":" + aname);
                std::string aval;
                if (rawIdx != 0xFFFFFFFF) aval = getStr(rawIdx);
                else if (dtype == 0x03) aval = getStr(dval);
                else if (dtype == 0x12) aval = dval ? "true" : "false";
                else if (dtype == 0x10) aval = std::to_string(static_cast<int32_t>(dval));
                else if (dtype == 0x01) { auto it = resMap.find(dval); if (it != resMap.end()) aval = it->second; else { char b[32]; snprintf(b, sizeof(b), "@0x%08X", dval); aval = b; } }
                else if (dtype == 0x02) { auto it = resMap.find(dval); if (it != resMap.end()) aval = "?" + it->second.substr(1); else { char b[32]; snprintf(b, sizeof(b), "?0x%08X", dval); aval = b; } }
                else if (dtype >= 0x1C && dtype <= 0x1F) { char b[32]; snprintf(b, sizeof(b), "#%08X", dval); aval = b; }
                else { char b[32]; snprintf(b, sizeof(b), "0x%X", dval); aval = b; }
                out.push_back(' '); out.append(aqname); out.append("=\""); out.append(xmlEsc(aval)); out.push_back('"');
            }
            stack.push_back({qname, false});
        } else if (ctype == 0x0103 && !stack.empty()) {
            auto t = stack.back(); stack.pop_back();
            if (t.hasChild) { indentStr(stack.size()); out.append("</" + t.name + ">\n"); } else out.append("/>\n");
        } else if (ctype == 0x0104 && pos + 20 <= pos + csize) {
            if (!stack.empty() && !stack.back().hasChild) { out.push_back('>'); stack.back().hasChild = true; }
            out.append(xmlEsc(getStr(rdU32(d + pos + 16))));
        }
        pos += csize;
    }
    while (!stack.empty()) {
        auto t = stack.back(); stack.pop_back();
        if (t.hasChild) { indentStr(stack.size()); out.append("</" + t.name + ">\n"); } else out.append("/>\n");
    }
    return out;
}

static int inspectFileEncoding(const char* path) {
    int fd = open(path, O_RDONLY); if (fd < 0) return 0;
    uint8_t buf[4096]; ssize_t n = read(fd, buf, sizeof(buf)); close(fd);
    if (n <= 0) return 0;
    if (n >= 8 && rdU16(buf) == 0x0003 && rdU16(buf + 2) == 0x0008) return 1;
    if (n >= 2 && ((buf[0] == 0xFF && buf[1] == 0xFE) || (buf[0] == 0xFE && buf[1] == 0xFF))) return 2;
    size_t nulls = 0, ctrl = 0;
    for (ssize_t i = 0; i < n; i++) { if (buf[i] == 0) nulls++; else if (buf[i] < 32 && buf[i] != '\n' && buf[i] != '\r' && buf[i] != '\t') ctrl++; }
    return (nulls > 0 || ctrl * 10 > static_cast<size_t>(n)) ? 3 : 0;
}

static jbyteArray strToByteArray(JNIEnv* env, const std::string& s) {
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(s.size()));
    if (arr && !s.empty()) env->SetByteArrayRegion(arr, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte*>(s.data()));
    return arr;
}

static const std::unordered_set<std::string>& kwSet() {
    static const std::unordered_set<std::string> kws = {
        "fun","val","var","class","object","interface","if","else","elif","for","while","do",
        "switch","case","break","continue","return","import","package","from","as","def","lambda",
        "async","await","try","catch","except","finally","throw","throws","new","this","super",
        "extends","implements","public","private","protected","static","final","void","int","long",
        "float","double","boolean","bool","char","string","String","auto","const","struct",
        "include","define","namespace","using","function","let","echo","print","println",
        "SELECT","FROM","WHERE","INSERT","UPDATE","DELETE","CREATE","TABLE","JOIN","ORDER","GROUP",
        "true","false","null","None","self","override","data","companion","lateinit","require","include_once",
        "RewriteEngine","RewriteRule","RewriteCond","RewriteBase","Options","AllowOverride","Order","Allow","Deny"
    };
    return kws;
}

class FileEngine {
public:
    ~FileEngine() { closeFile(); }
    void closeFile() { std::lock_guard<std::mutex> s(saveMtx_); std::lock_guard<std::mutex> l(mtx_); closeFileUnlocked(); }

    bool openFile(const std::string& path, int forceEncoding = -1) {
        std::lock_guard<std::mutex> s(saveMtx_); std::lock_guard<std::mutex> l(mtx_);
        closeFileUnlocked();
        int fd = open(path.c_str(), O_RDONLY); if (fd < 0) return false;
        struct stat st{}; if (fstat(fd, &st) != 0) { close(fd); return false; }
        size_t fsize = static_cast<size_t>(st.st_size);
        std::shared_ptr<MappedHolder> holder;
        if (fsize > 0) {
            void* m = mmap(nullptr, fsize, PROT_READ, MAP_PRIVATE, fd, 0);
            if (m == MAP_FAILED) { close(fd); return false; }
            madvise(m, fsize, MADV_SEQUENTIAL);
            holder = std::make_shared<MappedHolder>();
            holder->data = static_cast<const char*>(m);
            holder->size = fsize;
        }
        close(fd);

        bool decodedDone = false;
        std::string decodedStr;
        if (holder && holder->size > 0 && holder->size <= 16 * 1024 * 1024) {
            const uint8_t* u = reinterpret_cast<const uint8_t*>(holder->data);
            if (forceEncoding == 3) { decodedStr = decodeIso8859ToUtf8(holder->data, holder->size); decodedDone = true; }
            else if (forceEncoding == 1 || (forceEncoding < 0 && holder->size >= 8 && rdU16(u) == 0x0003 && rdU16(u + 2) == 0x0008)) {
                std::string d = decodeAxmlToUtf8(u, holder->size, path);
                if (!d.empty()) { decodedStr = std::move(d); decodedDone = true; }
            } else if (forceEncoding == 2 || (forceEncoding < 0 && holder->size >= 2 && ((u[0] == 0xFF && u[1] == 0xFE) || (u[0] == 0xFE && u[1] == 0xFF)))) {
                decodedStr = decodeUtf16ToUtf8(u, holder->size, u[0] == 0xFE); decodedDone = true;
            }
        }

        if (decodedDone) {
            auto sp = std::make_shared<const std::string>(std::move(decodedStr));
            if (!sp->empty()) pieces_.push_back({sp, nullptr, 0, sp->size(), countNewlines(sp->data(), sp->size())});
        } else if (holder) {
            size_t pos = (holder->size >= 3 && static_cast<uint8_t>(holder->data[0]) == 0xEF &&
                          static_cast<uint8_t>(holder->data[1]) == 0xBB && static_cast<uint8_t>(holder->data[2]) == 0xBF) ? 3 : 0;
            while (pos < holder->size) {
                size_t len = std::min<size_t>(262144, holder->size - pos);
                pieces_.push_back({nullptr, holder, pos, len, countNewlines(holder->data + pos, len)});
                pos += len;
            }
        }
        recalculateTotalLines(); currentPath_ = path; return true;
    }

    size_t getLineCount() const { return atomicTotalLines_.load(std::memory_order_relaxed); }
    size_t getFileSize() const { return atomicTotalBytes_.load(std::memory_order_relaxed); }

    bool isCrlf() {
        std::lock_guard<std::mutex> l(mtx_);
        if (totalBytes_ == 0) return false;
        return readRangeUnlocked(0, std::min<size_t>(4096, totalBytes_)).find("\r\n") != std::string::npos;
    }

    bool convertLineEndings(bool toCrlf) {
        std::lock_guard<std::mutex> l(mtx_);
        if (totalBytes_ > 32 * 1024 * 1024) return false;
        std::string all = readRangeUnlocked(0, totalBytes_), out;
        out.reserve(all.size() + (toCrlf ? totalLines_ : 0));
        for (size_t i = 0; i < all.size(); i++) {
            if (all[i] == '\r' && i + 1 < all.size() && all[i + 1] == '\n') { if (toCrlf) out.append("\r\n"); else out.push_back('\n'); i++; }
            else if (all[i] == '\n') { if (toCrlf) out.append("\r\n"); else out.push_back('\n'); }
            else out.push_back(all[i]);
        }
        pushUndoUnlocked(); pieces_.clear(); insertBytesUnlocked(0, out); recalculateTotalLines(); return true;
    }

    size_t getLineLength(size_t lineIndex) {
        std::lock_guard<std::mutex> l(mtx_);
        if (lineIndex >= totalLines_) return 0;
        size_t s = getByteOffsetOfLineUnlocked(lineIndex), e = (lineIndex + 1 < totalLines_) ? getByteOffsetOfLineUnlocked(lineIndex + 1) : totalBytes_;
        return (e > s) ? (e - s) : 0;
    }

    size_t getMaxLineLengthInRange(size_t startLine, size_t lineCount) {
        std::lock_guard<std::mutex> l(mtx_);
        if (startLine >= totalLines_ || lineCount == 0) return 0;
        size_t endLine = std::min(totalLines_, startLine + lineCount), maxLen = 0, prevOff = getByteOffsetOfLineUnlocked(startLine);
        for (size_t ln = startLine; ln < endLine; ln++) {
            size_t nextOff = (ln + 1 < totalLines_) ? getByteOffsetOfLineUnlocked(ln + 1) : totalBytes_;
            if (nextOff > prevOff) maxLen = std::max(maxLen, nextOff - prevOff);
            prevOff = nextOff;
        }
        return maxLen;
    }

    bool undo() {
        std::lock_guard<std::mutex> l(mtx_);
        if (undoStack_.empty()) return false;
        redoStack_.push_back({pieces_, totalBytes_});
        pieces_ = std::move(undoStack_.back().pieces); totalBytes_ = undoStack_.back().totalBytes; undoStack_.pop_back();
        recalculateTotalLines(); return true;
    }

    bool redo() {
        std::lock_guard<std::mutex> l(mtx_);
        if (redoStack_.empty()) return false;
        undoStack_.push_back({pieces_, totalBytes_});
        pieces_ = std::move(redoStack_.back().pieces); totalBytes_ = redoStack_.back().totalBytes; redoStack_.pop_back();
        recalculateTotalLines(); return true;
    }

    std::string getLine(size_t lineIndex, size_t maxBytes = 4096) {
        std::lock_guard<std::mutex> l(mtx_);
        return getLineUnlocked(lineIndex, maxBytes, true);
    }

    std::vector<std::string> getViewportLines(size_t startLine, size_t count, size_t maxBytesPerLine = 4096) {
        std::lock_guard<std::mutex> l(mtx_);
        std::vector<std::string> res;
        if (startLine >= totalLines_ || count == 0) return res;
        size_t endLine = std::min(totalLines_, startLine + count);
        res.reserve(endLine - startLine);
        size_t prevOff = getByteOffsetOfLineUnlocked(startLine);
        for (size_t ln = startLine; ln < endLine; ln++) {
            size_t nextOff = (ln + 1 < totalLines_) ? getByteOffsetOfLineUnlocked(ln + 1) : totalBytes_;
            if (nextOff > prevOff) {
                std::string raw = readRangeUnlocked(prevOff, std::min(nextOff - prevOff, maxBytesPerLine));
                while (!raw.empty() && (raw.back() == '\n' || raw.back() == '\r')) raw.pop_back();
                res.push_back(std::move(raw));
            } else res.emplace_back("");
            prevOff = nextOff;
        }
        return res;
    }

    // Returns flat IntArray tuples [relLine, startUtf16Col, endUtf16Col, tokenType]
    // tokenType: 1=kw, 2=str, 3=num, 4=comment, 5=tag, 6=attr, 7=css, 8=var, 9=key, 10=heading, 11..13=rainbow brackets
    std::vector<int32_t> tokenizeViewport(size_t startLine, size_t count, int langMode) {
        std::vector<int32_t> out;
        auto lines = getViewportLines(startLine, count, 2048);
        bool isMarkup = (langMode == 1), isCss = (langMode == 2), isJson = (langMode == 3), isMd = (langMode == 4);
        bool supportsHash = !isMd && !isCss && !isMarkup;
        bool inBlockComment = false;
        int bracketDepth = 0;
        const auto& kws = kwSet();

        for (size_t r = 0; r < lines.size() && out.size() < 12000; r++) {
            const std::string& s = lines[r];
            size_t n = s.size(), i = 0;
            bool inHtmlTag = false;

            auto emit = [&](size_t bStart, size_t bEnd, int type) {
                if (bEnd <= bStart) return;
                out.push_back(static_cast<int32_t>(r));
                out.push_back(static_cast<int32_t>(utf8ByteToUtf16Col(s, bStart)));
                out.push_back(static_cast<int32_t>(utf8ByteToUtf16Col(s, bEnd)));
                out.push_back(type);
            };

            while (i < n && out.size() < 12000) {
                if (inBlockComment) {
                    size_t end = s.find(isMarkup ? "-->" : "*/", i);
                    if (end == std::string::npos) { emit(i, n, 4); i = n; }
                    else { size_t cl = isMarkup ? 3 : 2; emit(i, end + cl, 4); i = end + cl; inBlockComment = false; }
                    continue;
                }
                char c = s[i];
                if (isMd && i == 0 && c == '#') { emit(0, n, 10); break; }
                if (isMarkup && c == '<' && i + 3 < n && s[i+1]=='!' && s[i+2]=='-' && s[i+3]=='-') {
                    size_t end = s.find("-->", i + 4);
                    if (end == std::string::npos) { emit(i, n, 4); inBlockComment = true; i = n; }
                    else { emit(i, end + 3, 4); i = end + 3; }
                    continue;
                }
                if (c == '/' && i + 1 < n && s[i+1] == '/') { emit(i, n, 4); break; }
                if (c == '/' && i + 1 < n && s[i+1] == '*') {
                    size_t end = s.find("*/", i + 2);
                    if (end == std::string::npos) { emit(i, n, 4); inBlockComment = true; i = n; }
                    else { emit(i, end + 2, 4); i = end + 2; }
                    continue;
                }
                if (supportsHash && c == '#') { emit(i, n, 4); break; }
                if ((isCss || isMarkup) && c == '#') {
                    size_t e = i + 1;
                    while (e < n && isxdigit(static_cast<unsigned char>(s[e]))) e++;
                    if (e - i - 1 >= 3 && e - i - 1 <= 8) { emit(i, e, 7); i = e; continue; }
                }
                if (c == '"' || c == '\'' || c == '`') {
                    char q = c; size_t e = i + 1;
                    while (e < n) {
                        if (s[e] == '\\') { e += 2; continue; }
                        if (s[e] == q) { e++; break; }
                        e++;
                    }
                    e = std::min(e, n);
                    int tp = 2;
                    if (isJson && q == '"') {
                        size_t k = e; while (k < n && (s[k] == ' ' || s[k] == '\t')) k++;
                        if (k < n && s[k] == ':') tp = 9;
                    }
                    emit(i, e, tp); i = e; continue;
                }
                if (c == '{' || c == '(' || c == '[') {
                    emit(i, i + 1, 11 + (bracketDepth % 3)); bracketDepth++; i++; continue;
                }
                if (c == '}' || c == ')' || c == ']') {
                    bracketDepth = std::max(0, bracketDepth - 1);
                    emit(i, i + 1, 11 + (bracketDepth % 3)); i++; continue;
                }
                if (isMarkup && c == '<' && i + 1 < n && (isalpha(static_cast<unsigned char>(s[i+1])) || s[i+1] == '/' || s[i+1] == '?' || s[i+1] == '!')) {
                    inHtmlTag = true; size_t e = i + 1; if (e < n && (s[e] == '/' || s[e] == '?')) e++;
                    while (e < n && (isalnum(static_cast<unsigned char>(s[e])) || s[e] == ':' || s[e] == '-' || s[e] == '_')) e++;
                    emit(i, e, 5); i = e; continue;
                }
                if (isMarkup && inHtmlTag) {
                    if (c == '/' && i + 1 < n && s[i+1] == '>') { emit(i, i + 2, 5); inHtmlTag = false; i += 2; continue; }
                    if (c == '>') { emit(i, i + 1, 5); inHtmlTag = false; i++; continue; }
                }
                if (c == '$' && i + 1 < n && (isalpha(static_cast<unsigned char>(s[i+1])) || s[i+1] == '_')) {
                    size_t e = i + 2; while (e < n && (isalnum(static_cast<unsigned char>(s[e])) || s[e] == '_')) e++;
                    emit(i, e, 8); i = e; continue;
                }
                if (isdigit(static_cast<unsigned char>(c)) && (i == 0 || (!isalnum(static_cast<unsigned char>(s[i-1])) && s[i-1] != '_'))) {
                    size_t e = i + 1; bool dot = false;
                    while (e < n) {
                        if (isdigit(static_cast<unsigned char>(s[e]))) e++;
                        else if (s[e] == '.' && !dot && e + 1 < n && isdigit(static_cast<unsigned char>(s[e+1]))) { dot = true; e++; }
                        else break;
                    }
                    emit(i, e, 3); i = e; continue;
                }
                if (isalpha(static_cast<unsigned char>(c)) || c == '_') {
                    size_t e = i + 1;
                    while (e < n && (isalnum(static_cast<unsigned char>(s[e])) || s[e] == '_' || ((isMarkup || isCss) && s[e] == '-'))) e++;
                    if (inHtmlTag && isMarkup) {
                        size_t k = e; while (k < n && (s[k] == ' ' || s[k] == '\t')) k++;
                        if (k < n && s[k] == '=') { emit(i, e, 6); i = e; continue; }
                    }
                    if (isCss) {
                        size_t k = e; while (k < n && (s[k] == ' ' || s[k] == '\t')) k++;
                        if (k < n && s[k] == ':') { emit(i, e, 7); i = e; continue; }
                    }
                    if (kws.count(s.substr(i, e - i))) emit(i, e, 1);
                    i = e; continue;
                }
                i++;
            }
        }
        return out;
    }

    // Exact cursor insert / delete / copy / cut / paste at (line, utf16Col)
    std::pair<size_t, size_t> insertAt(size_t line, size_t utf16Col, const std::string& text) {
        std::lock_guard<std::mutex> l(mtx_);
        pushUndoUnlocked();
        size_t pos = lineColToByteUnlocked(line, utf16Col);
        insertBytesUnlocked(pos, text);
        recalculateTotalLines();
        return byteOffsetToLineColUnlocked(pos + text.size());
    }

    std::pair<size_t, size_t> deleteRange(size_t sLine, size_t sCol, size_t eLine, size_t eCol) {
        std::lock_guard<std::mutex> l(mtx_);
        size_t sByte = lineColToByteUnlocked(sLine, sCol);
        size_t eByte = lineColToByteUnlocked(eLine, eCol);
        if (eByte < sByte) std::swap(sByte, eByte);
        if (eByte == sByte) return {sLine, sCol};
        pushUndoUnlocked();
        deleteBytesUnlocked(sByte, eByte - sByte);
        recalculateTotalLines();
        return byteOffsetToLineColUnlocked(sByte);
    }

    std::string copyRange(size_t sLine, size_t sCol, size_t eLine, size_t eCol, size_t maxSysBytes = 524288) {
        std::lock_guard<std::mutex> l(mtx_);
        size_t sByte = lineColToByteUnlocked(sLine, sCol);
        size_t eByte = lineColToByteUnlocked(eLine, eCol);
        if (eByte < sByte) std::swap(sByte, eByte);
        if (eByte == sByte) return "";
        copyBytesToClipUnlocked(sByte, eByte - sByte);
        return (clipBytes_ <= maxSysBytes) ? readRangeUnlocked(sByte, clipBytes_) : "";
    }

    std::pair<size_t, size_t> cutRange(size_t sLine, size_t sCol, size_t eLine, size_t eCol, std::string& sysOut, size_t maxSysBytes = 524288) {
        std::lock_guard<std::mutex> l(mtx_);
        size_t sByte = lineColToByteUnlocked(sLine, sCol);
        size_t eByte = lineColToByteUnlocked(eLine, eCol);
        if (eByte < sByte) std::swap(sByte, eByte);
        if (eByte == sByte) { sysOut.clear(); return {sLine, sCol}; }
        pushUndoUnlocked();
        copyBytesToClipUnlocked(sByte, eByte - sByte);
        sysOut = (clipBytes_ <= maxSysBytes) ? readRangeUnlocked(sByte, clipBytes_) : "";
        deleteBytesUnlocked(sByte, eByte - sByte);
        recalculateTotalLines();
        return byteOffsetToLineColUnlocked(sByte);
    }

    std::pair<size_t, size_t> pasteAt(size_t sLine, size_t sCol, size_t eLine, size_t eCol, bool useCppClip, const std::string& fallbackText) {
        std::lock_guard<std::mutex> l(mtx_);
        size_t sByte = lineColToByteUnlocked(sLine, sCol);
        size_t eByte = lineColToByteUnlocked(eLine, eCol);
        if (eByte < sByte) std::swap(sByte, eByte);
        pushUndoUnlocked();
        if (eByte > sByte) deleteBytesUnlocked(sByte, eByte - sByte);
        size_t inserted = 0;
        if (useCppClip && !clipPieces_.empty()) {
            insertPiecesUnlocked(sByte, clipPieces_);
            inserted = clipBytes_;
        } else if (!fallbackText.empty()) {
            insertBytesUnlocked(sByte, fallbackText);
            inserted = fallbackText.size();
        }
        recalculateTotalLines();
        return byteOffsetToLineColUnlocked(sByte + inserted);
    }

    std::string getLinesRange(size_t startLine, size_t lineCount, size_t maxBytes = 65536) {
        std::lock_guard<std::mutex> l(mtx_);
        if (startLine >= totalLines_ || lineCount == 0) return "";
        size_t endLine = std::min(totalLines_, startLine + lineCount), s = getByteOffsetOfLineUnlocked(startLine), e = (endLine < totalLines_) ? getByteOffsetOfLineUnlocked(endLine) : totalBytes_;
        if (e <= s) return "";
        std::string res = readRangeUnlocked(s, std::min(e - s, maxBytes));
        if (endLine < totalLines_ && !res.empty() && res.back() == '\n') res.pop_back();
        if (!res.empty() && res.back() == '\r') res.pop_back();
        return res;
    }

    std::string getSafeLinesWindow(size_t startLine, size_t maxLines, size_t maxBytes = 16384) {
        std::lock_guard<std::mutex> l(mtx_);
        if (startLine >= totalLines_ || maxLines == 0) return "0\n";
        size_t startByte = getByteOffsetOfLineUnlocked(startLine), endLimit = std::min(totalLines_, startLine + maxLines), actual = 0, lastEnd = startByte;
        for (size_t ln = startLine; ln < endLimit; ln++) {
            size_t lineEnd = (ln + 1 < totalLines_) ? getByteOffsetOfLineUnlocked(ln + 1) : totalBytes_;
            size_t span = lineEnd - startByte;
            if (actual > 0 && span > maxBytes) break;
            actual++; lastEnd = lineEnd; if (span >= maxBytes) break;
        }
        if (actual == 0) return "0\n";
        std::string body = readRangeUnlocked(startByte, std::min(lastEnd - startByte, maxBytes));
        if (startLine + actual < totalLines_ && !body.empty() && body.back() == '\n') body.pop_back();
        if (!body.empty() && body.back() == '\r') body.pop_back();
        return std::to_string(actual) + "\n" + body;
    }

    bool replaceLinesBlock(size_t startLine, size_t lineCount, const std::string& newBlock) {
        std::lock_guard<std::mutex> l(mtx_);
        if (startLine >= totalLines_ || lineCount == 0) return false;
        pushUndoUnlocked();
        size_t endLine = std::min(totalLines_, startLine + lineCount);
        size_t s = getByteOffsetOfLineUnlocked(startLine), e = (endLine < totalLines_) ? getByteOffsetOfLineUnlocked(endLine) : totalBytes_;
        size_t rEnd = (endLine < totalLines_ && e > s) ? (e - 1) : e;
        if (rEnd > s) { std::string t = readRangeUnlocked(rEnd - 1, 1); if (!t.empty() && t[0] == '\r') rEnd--; }
        deleteBytesUnlocked(s, rEnd - s); insertBytesUnlocked(s, newBlock); recalculateTotalLines(); return true;
    }

    bool insertNewLineAfter(size_t lineIndex, const std::string& content) {
        std::lock_guard<std::mutex> l(mtx_);
        if (lineIndex >= totalLines_) return false;
        pushUndoUnlocked();
        size_t pos = (lineIndex + 1 < totalLines_) ? getByteOffsetOfLineUnlocked(lineIndex + 1) : totalBytes_;
        insertBytesUnlocked(pos, (lineIndex + 1 < totalLines_) ? (content + "\n") : ("\n" + content));
        recalculateTotalLines(); return true;
    }

    bool deleteLine(size_t lineIndex) {
        std::lock_guard<std::mutex> l(mtx_);
        if (lineIndex >= totalLines_) return false;
        pushUndoUnlocked();
        size_t s = getByteOffsetOfLineUnlocked(lineIndex), e = (lineIndex + 1 < totalLines_) ? getByteOffsetOfLineUnlocked(lineIndex + 1) : totalBytes_;
        if (e == totalBytes_ && s > 0) s--;
        deleteBytesUnlocked(s, e - s); recalculateTotalLines(); return true;
    }

    std::string copyAll(size_t maxSys = 524288) {
        std::lock_guard<std::mutex> l(mtx_);
        clipPieces_ = pieces_; clipBytes_ = totalBytes_;
        return (totalBytes_ <= maxSys) ? readRangeUnlocked(0, totalBytes_) : "";
    }

    std::string cutAll(size_t maxSys = 524288) {
        std::lock_guard<std::mutex> l(mtx_);
        pushUndoUnlocked();
        clipPieces_ = pieces_; clipBytes_ = totalBytes_;
        std::string out = (totalBytes_ <= maxSys) ? readRangeUnlocked(0, totalBytes_) : "";
        pieces_.clear(); recalculateTotalLines(); return out;
    }

    bool pasteClipAtEnd() {
        std::lock_guard<std::mutex> l(mtx_);
        if (clipPieces_.empty()) return false;
        pushUndoUnlocked();
        for (const auto& p : clipPieces_) pieces_.push_back(p);
        recalculateTotalLines(); return true;
    }

    bool hasCppClipboard() { std::lock_guard<std::mutex> l(mtx_); return clipBytes_ > 0 && !clipPieces_.empty(); }

    bool sortOrDedupLines(bool dedupOnly) {
        std::lock_guard<std::mutex> l(mtx_);
        if (totalBytes_ > 32 * 1024 * 1024) return false;
        std::string all = readRangeUnlocked(0, totalBytes_);
        std::vector<std::string> lines; size_t pos = 0;
        while (pos <= all.size()) {
            size_t nl = all.find('\n', pos);
            if (nl == std::string::npos) { lines.push_back(all.substr(pos)); break; }
            std::string ln = all.substr(pos, nl - pos); if (!ln.empty() && ln.back() == '\r') ln.pop_back();
            lines.push_back(std::move(ln)); pos = nl + 1;
        }
        std::string res; res.reserve(all.size());
        if (dedupOnly) { std::unordered_set<std::string> seen; for (const auto& ln : lines) if (seen.insert(ln).second) { if (!res.empty()) res.push_back('\n'); res.append(ln); } }
        else { std::sort(lines.begin(), lines.end()); for (size_t i = 0; i < lines.size(); i++) { if (i > 0) res.push_back('\n'); res.append(lines[i]); } }
        pushUndoUnlocked(); pieces_.clear(); insertBytesUnlocked(0, res); recalculateTotalLines(); return true;
    }

    long long searchFirst(const std::string& query, size_t startLine) {
        std::lock_guard<std::mutex> l(mtx_);
        if (query.empty() || startLine >= totalLines_) return -1;
        size_t qLen = query.size(), scanPos = getByteOffsetOfLineUnlocked(startLine), curLine = startLine;
        const size_t WIN = 524288;
        while (scanPos < totalBytes_) {
            size_t rLen = std::min(WIN + qLen - 1, totalBytes_ - scanPos);
            std::string buf = readRangeUnlocked(scanPos, rLen);
            size_t found = buf.find(query);
            if (found != std::string::npos) return static_cast<long long>(curLine + countNewlines(buf.data(), found));
            size_t adv = (scanPos + rLen < totalBytes_) ? std::min(WIN, buf.size()) : buf.size();
            if (adv == 0) break;
            curLine += countNewlines(buf.data(), adv); scanPos += adv;
        }
        return -1;
    }

    size_t replaceAll(const std::string& query, const std::string& rep) {
        std::lock_guard<std::mutex> l(mtx_);
        if (query.empty() || totalBytes_ < query.size()) return 0;
        std::vector<size_t> matches; const size_t qLen = query.size(), WIN = 1048576; size_t scanPos = 0;
        while (scanPos < totalBytes_) {
            size_t rLen = std::min(WIN + qLen - 1, totalBytes_ - scanPos);
            std::string buf = readRangeUnlocked(scanPos, rLen);
            size_t local = 0, safe = (scanPos + rLen < totalBytes_) ? std::min(WIN, buf.size()) : buf.size();
            while (local < safe) { size_t f = buf.find(query, local); if (f == std::string::npos || f >= safe) break; matches.push_back(scanPos + f); local = f + qLen; }
            scanPos += std::max<size_t>(WIN, local > WIN ? local : WIN);
        }
        if (matches.empty()) return 0;
        pushUndoUnlocked();
        auto repPtr = std::make_shared<const std::string>(rep);
        size_t repLen = rep.size(), repNl = countNewlines(rep.data(), repLen);
        std::vector<Piece> next; next.reserve(pieces_.size() + matches.size() * 2);
        size_t curByte = 0, mIdx = 0, skip = 0;
        for (const auto& p : pieces_) {
            if (skip >= p.length) { skip -= p.length; curByte += p.length; continue; }
            size_t lPos = skip; skip = 0;
            while (mIdx < matches.size()) {
                size_t mG = matches[mIdx]; if (mG >= curByte + p.length) break;
                size_t mL = mG - curByte;
                if (mL > lPos) next.push_back(slicePiece(p, lPos, mL - lPos));
                if (repLen > 0) next.push_back({repPtr, nullptr, 0, repLen, repNl});
                size_t av = p.length - mL;
                if (av >= qLen) { lPos = mL + qLen; skip = 0; } else { lPos = p.length; skip = qLen - av; }
                mIdx++;
            }
            if (lPos < p.length) next.push_back(slicePiece(p, lPos, p.length - lPos));
            curByte += p.length;
        }
        pieces_.swap(next); recalculateTotalLines(); return matches.size();
    }

    bool saveFileWithEncoding(const std::string& targetPath, int encMode = 0) {
        std::lock_guard<std::mutex> s(saveMtx_);
        std::vector<Piece> sp; size_t stot = 0;
        { std::lock_guard<std::mutex> l(mtx_); sp = pieces_; stot = totalBytes_; }
        std::string tmpPath = targetPath + ".zihadtmp";
        FILE* f = fopen(tmpPath.c_str(), "wb"); if (!f) return false;
        char ioBuf[65536]; setvbuf(f, ioBuf, _IOFBF, sizeof(ioBuf));
        if (encMode == 1) { const uint8_t b[3] = {0xEF, 0xBB, 0xBF}; fwrite(b, 1, 3, f); }
        if (encMode == 2 || encMode == 3) {
            if (stot > 32 * 1024 * 1024) { fclose(f); unlink(tmpPath.c_str()); return false; }
            std::string utf8; utf8.reserve(stot);
            for (const auto& p : sp) if (p.length > 0) utf8.append(p.ptr(), p.length);
            bool be = (encMode == 3);
            uint8_t bom[2] = {static_cast<uint8_t>(be ? 0xFE : 0xFF), static_cast<uint8_t>(be ? 0xFF : 0xFE)}; fwrite(bom, 1, 2, f);
            for (size_t i = 0; i < utf8.size();) {
                uint8_t c = static_cast<uint8_t>(utf8[i]); uint32_t cp = 0;
                if (c < 0x80) { cp = c; i++; }
                else if ((c & 0xE0) == 0xC0 && i + 1 < utf8.size()) { cp = ((c & 0x1F) << 6) | (utf8[i + 1] & 0x3F); i += 2; }
                else if ((c & 0xF0) == 0xE0 && i + 2 < utf8.size()) { cp = ((c & 0x0F) << 12) | ((utf8[i + 1] & 0x3F) << 6) | (utf8[i + 2] & 0x3F); i += 3; }
                else if ((c & 0xF8) == 0xF0 && i + 3 < utf8.size()) { cp = ((c & 0x07) << 18) | ((utf8[i + 1] & 0x3F) << 12) | ((utf8[i + 2] & 0x3F) << 6) | (utf8[i + 3] & 0x3F); i += 4; }
                else { cp = '?'; i++; }
                auto w16 = [&](uint16_t u) { uint8_t b[2] = {static_cast<uint8_t>(be ? (u >> 8) : (u & 0xFF)), static_cast<uint8_t>(be ? (u & 0xFF) : (u >> 8))}; fwrite(b, 1, 2, f); };
                if (cp <= 0xFFFF) w16(static_cast<uint16_t>(cp));
                else { cp -= 0x10000; w16(static_cast<uint16_t>(0xD800 + (cp >> 10))); w16(static_cast<uint16_t>(0xDC00 + (cp & 0x3FF))); }
            }
        } else {
            for (const auto& p : sp) {
                if (p.length > 0 && fwrite(p.ptr(), 1, p.length, f) != p.length) { fclose(f); unlink(tmpPath.c_str()); return false; }
            }
        }
        fflush(f); fsync(fileno(f)); fclose(f);
        if (rename(tmpPath.c_str(), targetPath.c_str()) != 0) { unlink(tmpPath.c_str()); return false; }
        return true;
    }

private:
    std::mutex mtx_, saveMtx_;
    std::string currentPath_;
    std::vector<Piece> pieces_; std::vector<size_t> pieceStartLines_, pieceStartBytes_;
    std::deque<Snapshot> undoStack_, redoStack_;
    size_t totalBytes_ = 0, totalLines_ = 1;
    std::atomic<size_t> atomicTotalBytes_{0}, atomicTotalLines_{1};
    mutable bool cacheValid_ = false; mutable size_t cachedLineIdx_ = 0, cachedByteOffset_ = 0;

    std::vector<Piece> clipPieces_;
    size_t clipBytes_ = 0;

    void pushUndoUnlocked() {
        size_t cap = (pieces_.size() < 3000) ? 500 : 60;
        while (undoStack_.size() >= cap) undoStack_.pop_front();
        undoStack_.push_back({pieces_, totalBytes_}); redoStack_.clear();
    }
    void closeFileUnlocked() {
        pieces_.clear(); pieceStartLines_.clear(); pieceStartBytes_.clear(); undoStack_.clear(); redoStack_.clear();
        totalBytes_ = 0; totalLines_ = 1; atomicTotalBytes_.store(0); atomicTotalLines_.store(1);
        currentPath_.clear(); cacheValid_ = false;
    }
    void recalculateTotalLines() {
        size_t nl = 0, bytes = 0; pieceStartLines_.clear(); pieceStartBytes_.clear();
        pieceStartLines_.reserve(pieces_.size()); pieceStartBytes_.reserve(pieces_.size());
        for (const auto& p : pieces_) { pieceStartLines_.push_back(nl); pieceStartBytes_.push_back(bytes); nl += p.newlines; bytes += p.length; }
        totalLines_ = nl + 1; totalBytes_ = bytes;
        atomicTotalLines_.store(totalLines_, std::memory_order_relaxed);
        atomicTotalBytes_.store(totalBytes_, std::memory_order_relaxed);
        cacheValid_ = false;
    }
    size_t findNextLineStartFromUnlocked(size_t startByte) const {
        if (pieces_.empty() || startByte >= totalBytes_) return totalBytes_;
        auto it = std::upper_bound(pieceStartBytes_.begin(), pieceStartBytes_.end(), startByte);
        size_t idx = (it == pieceStartBytes_.begin()) ? 0 : static_cast<size_t>((it - pieceStartBytes_.begin()) - 1);
        for (size_t i = idx; i < pieces_.size(); i++) {
            size_t cb = pieceStartBytes_[i]; const Piece& p = pieces_[i];
            size_t off = (startByte > cb) ? (startByte - cb) : 0;
            if (off < p.length) {
                const char* base = p.ptr(); const void* f = memchr(base + off, '\n', p.length - off);
                if (f) return cb + static_cast<size_t>(static_cast<const char*>(f) - base) + 1;
            }
        }
        return totalBytes_;
    }
    size_t getByteOffsetOfLineUnlocked(size_t targetLine) const {
        if (targetLine == 0) return 0;
        if (targetLine >= totalLines_) return totalBytes_;
        if (cacheValid_) {
            if (targetLine == cachedLineIdx_) return cachedByteOffset_;
            if (targetLine == cachedLineIdx_ + 1) {
                size_t n = findNextLineStartFromUnlocked(cachedByteOffset_);
                cachedLineIdx_ = targetLine; cachedByteOffset_ = n; return n;
            }
        }
        if (pieces_.empty()) return totalBytes_;
        auto it = std::lower_bound(pieceStartLines_.begin(), pieceStartLines_.end(), targetLine);
        if (it == pieceStartLines_.begin()) return 0;
        size_t idx = static_cast<size_t>((it - pieceStartLines_.begin()) - 1);
        const Piece& p = pieces_[idx]; size_t needed = targetLine - pieceStartLines_[idx];
        const char* base = p.ptr(); const char* cur = base; const char* end = base + p.length;
        while (needed > 0 && cur < end) { const void* f = memchr(cur, '\n', static_cast<size_t>(end - cur)); if (!f) break; cur = static_cast<const char*>(f) + 1; needed--; }
        size_t res = pieceStartBytes_[idx] + static_cast<size_t>(cur - base);
        cacheValid_ = true; cachedLineIdx_ = targetLine; cachedByteOffset_ = res; return res;
    }
    std::string getLineUnlocked(size_t lineIndex, size_t maxBytes, bool addTrunc) const {
        if (lineIndex >= totalLines_) return "";
        size_t s = getByteOffsetOfLineUnlocked(lineIndex), e = (lineIndex + 1 < totalLines_) ? getByteOffsetOfLineUnlocked(lineIndex + 1) : totalBytes_;
        if (e <= s) return "";
        std::string raw = readRangeUnlocked(s, std::min(e - s, maxBytes));
        while (!raw.empty() && (raw.back() == '\n' || raw.back() == '\r')) raw.pop_back();
        if (addTrunc && (e - s) > maxBytes) raw += " ... [Truncated]";
        return raw;
    }
    size_t lineColToByteUnlocked(size_t line, size_t utf16Col) const {
        if (line >= totalLines_) return totalBytes_;
        size_t lineStart = getByteOffsetOfLineUnlocked(line);
        std::string ln = getLineUnlocked(line, 16384, false);
        return std::min(totalBytes_, lineStart + utf16ColToUtf8Byte(ln, utf16Col));
    }
    std::pair<size_t, size_t> byteOffsetToLineColUnlocked(size_t bytePos) const {
        bytePos = std::min(bytePos, totalBytes_);
        if (pieces_.empty() || bytePos == 0) return {0, 0};
        auto it = std::upper_bound(pieceStartBytes_.begin(), pieceStartBytes_.end(), bytePos);
        size_t idx = (it == pieceStartBytes_.begin()) ? 0 : static_cast<size_t>((it - pieceStartBytes_.begin()) - 1);
        size_t rel = bytePos - pieceStartBytes_[idx];
        size_t line = pieceStartLines_[idx] + countNewlines(pieces_[idx].ptr(), std::min(rel, pieces_[idx].length));
        size_t lineStart = getByteOffsetOfLineUnlocked(line);
        std::string prefix = readRangeUnlocked(lineStart, std::min<size_t>(bytePos - lineStart, 16384));
        return {line, utf8ByteToUtf16Col(prefix, prefix.size())};
    }
    std::string readRangeUnlocked(size_t startByte, size_t len) const {
        if (startByte >= totalBytes_ || len == 0 || pieces_.empty()) return "";
        len = std::min(len, totalBytes_ - startByte); std::string out; out.reserve(len);
        auto it = std::upper_bound(pieceStartBytes_.begin(), pieceStartBytes_.end(), startByte);
        size_t idx = (it == pieceStartBytes_.begin()) ? 0 : static_cast<size_t>((it - pieceStartBytes_.begin()) - 1);
        for (size_t i = idx; i < pieces_.size(); i++) {
            size_t cb = pieceStartBytes_[i]; if (cb >= startByte + len) break;
            const Piece& p = pieces_[i];
            if (cb + p.length > startByte) {
                size_t from = (startByte > cb) ? (startByte - cb) : 0, to = std::min(p.length, (startByte + len) - cb);
                out.append(p.ptr() + from, to - from);
            }
        }
        return out;
    }
    void copyBytesToClipUnlocked(size_t startByte, size_t len) {
        clipPieces_.clear(); clipBytes_ = 0;
        if (startByte >= totalBytes_ || len == 0 || pieces_.empty()) return;
        len = std::min(len, totalBytes_ - startByte);
        auto it = std::upper_bound(pieceStartBytes_.begin(), pieceStartBytes_.end(), startByte);
        size_t idx = (it == pieceStartBytes_.begin()) ? 0 : static_cast<size_t>((it - pieceStartBytes_.begin()) - 1);
        for (size_t i = idx; i < pieces_.size(); i++) {
            size_t cb = pieceStartBytes_[i]; if (cb >= startByte + len) break;
            const Piece& p = pieces_[i];
            if (cb + p.length > startByte) {
                size_t from = (startByte > cb) ? (startByte - cb) : 0, to = std::min(p.length, (startByte + len) - cb);
                if (to > from) { clipPieces_.push_back(slicePiece(p, from, to - from)); clipBytes_ += (to - from); }
            }
        }
    }
    void deleteBytesUnlocked(size_t pos, size_t delLen) {
        if (delLen == 0 || pos >= totalBytes_) return;
        delLen = std::min(delLen, totalBytes_ - pos); size_t delEnd = pos + delLen;
        std::vector<Piece> next; next.reserve(pieces_.size() + 2); size_t cur = 0;
        for (const auto& p : pieces_) {
            size_t pEnd = cur + p.length;
            if (pEnd <= pos || cur >= delEnd) next.push_back(p);
            else {
                if (cur < pos) next.push_back(slicePiece(p, 0, pos - cur));
                if (pEnd > delEnd) next.push_back(slicePiece(p, delEnd - cur, pEnd - delEnd));
            }
            cur = pEnd;
        }
        pieces_.swap(next); totalBytes_ -= delLen;
    }
    void insertPiecesUnlocked(size_t pos, const std::vector<Piece>& insList) {
        if (insList.empty()) return;
        pos = std::min(pos, totalBytes_);
        size_t insBytes = 0; for (const auto& ip : insList) insBytes += ip.length;
        if (pieces_.empty()) { pieces_ = insList; totalBytes_ += insBytes; return; }
        std::vector<Piece> next; next.reserve(pieces_.size() + insList.size() + 2);
        size_t cur = 0; bool ins = false;
        for (const auto& p : pieces_) {
            size_t pEnd = cur + p.length;
            if (!ins && pos >= cur && pos <= pEnd) {
                if (pos == cur) { next.insert(next.end(), insList.begin(), insList.end()); next.push_back(p); }
                else if (pos == pEnd) { next.push_back(p); next.insert(next.end(), insList.begin(), insList.end()); }
                else {
                    next.push_back(slicePiece(p, 0, pos - cur));
                    next.insert(next.end(), insList.begin(), insList.end());
                    next.push_back(slicePiece(p, pos - cur, pEnd - pos));
                }
                ins = true;
            } else next.push_back(p);
            cur = pEnd;
        }
        pieces_.swap(next); totalBytes_ += insBytes;
    }
    void insertBytesUnlocked(size_t pos, const std::string& text) {
        if (text.empty()) return;
        auto sp = std::make_shared<const std::string>(text);
        Piece np{sp, nullptr, 0, sp->size(), countNewlines(sp->data(), sp->size())};
        insertPiecesUnlocked(pos, {np});
    }
};

// Formatters, Grep, Diff, LocalHttpServer (same fast native engines)
static std::string formatJsonCpp(const std::string& src, bool minify) {
    std::string out; out.reserve(src.size() + src.size() / 4); int indent = 0; bool inStr = false, esc = false;
    auto pushI = [&](int n) { if (minify) return; out.push_back('\n'); for (int i = 0; i < n * 2; i++) out.push_back(' '); };
    for (char c : src) {
        if (inStr) { out.push_back(c); if (esc) esc = false; else if (c == '\\') esc = true; else if (c == '"') inStr = false; continue; }
        if (c == ' ' || c == '\n' || c == '\r' || c == '\t') continue;
        if (c == '"') { inStr = true; out.push_back(c); }
        else if (c == '{' || c == '[') { out.push_back(c); indent++; pushI(indent); }
        else if (c == '}' || c == ']') { indent = std::max(0, indent - 1); pushI(indent); out.push_back(c); }
        else if (c == ',') { out.push_back(c); pushI(indent); }
        else if (c == ':') out.append(minify ? ":" : ": "); else out.push_back(c);
    }
    return out;
}
static std::string formatHtmlCpp(const std::string& src, bool minify) {
    std::string out; out.reserve(src.size() + 256); int indent = 0; size_t i = 0, n = src.size();
    auto pushNL = [&](int ind) { if (minify) return; if (!out.empty() && out.back() != '\n') out.push_back('\n'); for (int k = 0; k < ind * 2; k++) out.push_back(' '); };
    while (i < n) {
        if (src[i] == '<') {
            size_t end = src.find('>', i); if (end == std::string::npos) { out.append(src.substr(i)); break; }
            std::string tag = src.substr(i, end - i + 1); bool isClose = tag.size() > 2 && tag[1] == '/';
            bool isVoid = (tag.size() > 2 && tag[tag.size() - 2] == '/') || tag.rfind("<!", 0) == 0 || tag.rfind("<?", 0) == 0 || tag.rfind("<br", 0) == 0 || tag.rfind("<hr", 0) == 0 || tag.rfind("<img", 0) == 0 || tag.rfind("<meta", 0) == 0 || tag.rfind("<link", 0) == 0 || tag.rfind("<input", 0) == 0;
            if (isClose) indent = std::max(0, indent - 1);
            pushNL(indent); out.append(tag); if (!isClose && !isVoid) indent++; i = end + 1;
        } else {
            size_t next = src.find('<', i); std::string txt = (next == std::string::npos) ? src.substr(i) : src.substr(i, next - i);
            size_t a = txt.find_first_not_of(" \t\r\n"), b = txt.find_last_not_of(" \t\r\n");
            if (a != std::string::npos) { pushNL(indent); out.append(txt.substr(a, b - a + 1)); }
            if (next == std::string::npos) break;
            i = next;
        }
    }
    return out;
}
static std::string formatCssCpp(const std::string& src, bool minify) {
    std::string out; out.reserve(src.size() + 128); int indent = 0; bool inStr = false; char q = 0;
    auto pushNL = [&](int ind) { if (minify) return; if (!out.empty() && out.back() != '\n') out.push_back('\n'); for (int k = 0; k < ind * 2; k++) out.push_back(' '); };
    for (size_t i = 0; i < src.size(); i++) {
        char c = src[i];
        if (inStr) { out.push_back(c); if (c == q && (i == 0 || src[i - 1] != '\\')) inStr = false; continue; }
        if (c == '"' || c == '\'') { inStr = true; q = c; out.push_back(c); continue; }
        if (c == '/' && i + 1 < src.size() && src[i + 1] == '*') { size_t end = src.find("*/", i + 2); if (end == std::string::npos) end = src.size() - 2; if (!minify) out.append(src.substr(i, end - i + 2)); i = end + 1; continue; }
        if (c == '{') { if (!minify && !out.empty() && out.back() != ' ') out.push_back(' '); out.push_back('{'); indent++; pushNL(indent); }
        else if (c == '}') { indent = std::max(0, indent - 1); pushNL(indent); out.push_back('}'); pushNL(indent); }
        else if (c == ';') { out.push_back(';'); pushNL(indent); }
        else if (c == '\n' || c == '\r' || c == '\t') { if (!out.empty() && out.back() != ' ' && out.back() != '\n' && out.back() != '{' && out.back() != ';') out.push_back(' '); }
        else if (c == ' ') { if (!out.empty() && out.back() != ' ' && out.back() != '\n' && out.back() != ':') out.push_back(' '); }
        else { out.push_back(c); if (c == ':' && !minify) out.push_back(' '); }
    }
    return out;
}
static std::string formatCStyleCpp(const std::string& src) {
    std::string out; out.reserve(src.size() + 256); int indent = 0; size_t pos = 0;
    while (pos <= src.size()) {
        size_t nl = src.find('\n', pos); std::string line = (nl == std::string::npos) ? src.substr(pos) : src.substr(pos, nl - pos);
        size_t a = line.find_first_not_of(" \t\r"), b = line.find_last_not_of(" \t\r");
        std::string t = (a == std::string::npos) ? "" : line.substr(a, b - a + 1);
        if (!t.empty() && (t[0] == '}' || t[0] == ']')) indent = std::max(0, indent - 1);
        if (!t.empty()) { for (int k = 0; k < indent * 2; k++) out.push_back(' '); out.append(t); }
        if (nl == std::string::npos) break;
        out.push_back('\n'); int d = 0; bool inStr = false; char q = 0;
        for (size_t i = 0; i < t.size(); i++) {
            char c = t[i]; if (inStr) { if (c == q && (i == 0 || t[i - 1] != '\\')) inStr = false; continue; }
            if (c == '/' && i + 1 < t.size() && t[i + 1] == '/') break;
            if (c == '"' || c == '\'' || c == '`') { inStr = true; q = c; continue; }
            if (c == '{' || c == '[') d++; else if (c == '}' || c == ']') d--;
        }
        if (!t.empty() && (t[0] == '}' || t[0] == ']')) d++;
        indent = std::max(0, indent + d); pos = nl + 1;
    }
    return out;
}
static std::string formatSqlCpp(const std::string& src) {
    static const char* clauses[] = {"SELECT","FROM","WHERE","INNER JOIN","LEFT JOIN","JOIN","GROUP BY","ORDER BY","HAVING","LIMIT","INSERT INTO","VALUES","UPDATE","SET","DELETE FROM"};
    std::string out = src;
    for (const char* cl : clauses) {
        size_t clen = strlen(cl);
        for (size_t i = 0; i + clen <= out.size(); i++) {
            bool m = true; for (size_t k = 0; k < clen; k++) if (toupper(static_cast<unsigned char>(out[i + k])) != cl[k]) { m = false; break; }
            if (m && (i == 0 || isspace(static_cast<unsigned char>(out[i - 1]))) && (i + clen == out.size() || isspace(static_cast<unsigned char>(out[i + clen])))) {
                for (size_t k = 0; k < clen; k++) out[i + k] = cl[k];
                if (i > 0 && out[i - 1] != '\n') out.insert(i, "\n");
            }
        }
    }
    return out;
}

static std::vector<std::string> splitLinesLimited(const MappedReadOnly& f, size_t maxLines = 2500) {
    std::vector<std::string> lines; const char* d = reinterpret_cast<const char*>(f.data); size_t start = 0;
    for (size_t i = 0; i <= f.size && lines.size() < maxLines; i++) {
        if (i == f.size || d[i] == '\n') { std::string ln(d + start, i - start); if (!ln.empty() && ln.back() == '\r') ln.pop_back(); lines.push_back(std::move(ln)); start = i + 1; }
    }
    return lines;
}
static std::string diffFilesCpp(const char* pathA, const char* pathB) {
    MappedReadOnly fA, fB; if (!fA.map(pathA) || !fB.map(pathB)) return "!Failed to open files";
    auto A = splitLinesLimited(fA), B = splitLinesLimited(fB); size_t n = A.size(), m = B.size(); std::string out;
    if (n <= 1200 && m <= 1200) {
        std::vector<int> dp((n + 1) * (m + 1), 0); auto at = [&](size_t i, size_t j) -> int& { return dp[i * (m + 1) + j]; };
        for (size_t i = n; i-- > 0;) for (size_t j = m; j-- > 0;) at(i, j) = (A[i] == B[j]) ? (1 + at(i + 1, j + 1)) : std::max(at(i + 1, j), at(i, j + 1));
        size_t i = 0, j = 0;
        while (i < n || j < m) {
            if (i < n && j < m && A[i] == B[j]) { out.push_back('='); out.append(A[i]); out.push_back('\n'); i++; j++; }
            else if (j < m && (i == n || at(i, j + 1) >= at(i + 1, j))) { out.push_back('+'); out.append(B[j]); out.push_back('\n'); j++; }
            else { out.push_back('-'); out.append(A[i]); out.push_back('\n'); i++; }
        }
    } else {
        size_t i = 0, j = 0;
        while (i < n || j < m) {
            if (i < n && j < m && A[i] == B[j]) { out.push_back('='); out.append(A[i]); out.push_back('\n'); i++; j++; }
            else {
                bool synced = false;
                for (size_t d = 1; d <= 20 && !synced; d++) {
                    if (j + d < m && i < n && A[i] == B[j + d]) { for (size_t k = 0; k < d; k++) { out.push_back('+'); out.append(B[j + k]); out.push_back('\n'); } j += d; synced = true; }
                    else if (i + d < n && j < m && A[i + d] == B[j]) { for (size_t k = 0; k < d; k++) { out.push_back('-'); out.append(A[i + k]); out.push_back('\n'); } i += d; synced = true; }
                }
                if (!synced) { if (i < n) { out.push_back('-'); out.append(A[i++]); out.push_back('\n'); } if (j < m) { out.push_back('+'); out.append(B[j++]); out.push_back('\n'); } }
            }
        }
    }
    return out;
}

class LocalHttpServer {
public:
    bool start(const std::string& rootDir, int port, bool allowLan) {
        stop(); rootDir_ = rootDir; while (rootDir_.size() > 1 && rootDir_.back() == '/') rootDir_.pop_back(); port_ = port;
        serverFd_ = socket(AF_INET, SOCK_STREAM, 0); if (serverFd_ < 0) return false;
        int opt = 1; setsockopt(serverFd_, SOL_SOCKET, SO_REUSEADDR, &opt, sizeof(opt));
        sockaddr_in addr{}; addr.sin_family = AF_INET; addr.sin_addr.s_addr = htonl(allowLan ? INADDR_ANY : INADDR_LOOPBACK); addr.sin_port = htons(static_cast<uint16_t>(port_));
        if (bind(serverFd_, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) < 0 || listen(serverFd_, 16) < 0) { close(serverFd_); serverFd_ = -1; return false; }
        running_ = true; if (pthread_create(&thread_, nullptr, &LocalHttpServer::threadEntry, this) != 0) { running_ = false; close(serverFd_); serverFd_ = -1; return false; }
        hasThread_ = true; return true;
    }
    void stop() { running_ = false; if (serverFd_ >= 0) { shutdown(serverFd_, SHUT_RDWR); close(serverFd_); serverFd_ = -1; } if (hasThread_) { pthread_join(thread_, nullptr); hasThread_ = false; } }
    bool isRunning() const { return running_.load(); }
    ~LocalHttpServer() { stop(); }
private:
    std::atomic<bool> running_{false}; int serverFd_ = -1, port_ = 8080; std::string rootDir_; pthread_t thread_{}; bool hasThread_ = false;
    static void* threadEntry(void* arg) { static_cast<LocalHttpServer*>(arg)->serveLoop(); return nullptr; }
    static std::string mimeFor(const std::string& path) {
        auto ends = [&](const char* e) { size_t n = strlen(e); return path.size() >= n && strcasecmp(path.c_str() + path.size() - n, e) == 0; };
        if (ends(".html") || ends(".htm")) return "text/html; charset=utf-8"; if (ends(".css")) return "text/css; charset=utf-8";
        if (ends(".js") || ends(".mjs")) return "application/javascript; charset=utf-8"; if (ends(".json") || ends(".geojson")) return "application/json; charset=utf-8";
        if (ends(".svg")) return "image/svg+xml"; if (ends(".png")) return "image/png"; if (ends(".jpg") || ends(".jpeg")) return "image/jpeg";
        if (ends(".gif")) return "image/gif"; if (ends(".wasm")) return "application/wasm"; return "text/plain; charset=utf-8";
    }
    void serveLoop() {
        while (running_) {
            fd_set rfds; FD_ZERO(&rfds); if (serverFd_ < 0) break; FD_SET(serverFd_, &rfds); timeval tv{0, 200000};
            if (select(serverFd_ + 1, &rfds, nullptr, nullptr, &tv) <= 0 || !running_) continue;
            int client = accept(serverFd_, nullptr, nullptr); if (client < 0) continue; handleClient(client); close(client);
        }
    }
    void handleClient(int client) {
        char req[2048]; ssize_t n = recv(client, req, sizeof(req) - 1, 0); if (n <= 0) return; req[n] = '\0';
        char m[16] = {0}, raw[1024] = {0}; if (sscanf(req, "%15s %1023s", m, raw) != 2) return;
        std::string rel(raw); size_t qp = rel.find('?'); if (qp != std::string::npos) rel = rel.substr(0, qp);
        if (rel == "/" || rel.empty()) rel = "/index.html";
        if (rel.find("..") != std::string::npos) { const char* f = "HTTP/1.1 403 Forbidden\r\nContent-Length: 9\r\nConnection: close\r\n\r\nForbidden"; send(client, f, strlen(f), MSG_NOSIGNAL); return; }
        std::string full = rootDir_ + rel; int fd = open(full.c_str(), O_RDONLY); struct stat st{};
        if (fd < 0 || fstat(fd, &st) != 0 || S_ISDIR(st.st_mode)) { if (fd >= 0) close(fd); const char* nf = "HTTP/1.1 404 Not Found\r\nContent-Length: 9\r\nConnection: close\r\n\r\nNot Found"; send(client, nf, strlen(nf), MSG_NOSIGNAL); return; }
        char hdr[512]; int hl = snprintf(hdr, sizeof(hdr), "HTTP/1.1 200 OK\r\nContent-Type: %s\r\nContent-Length: %lld\r\nAccess-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n", mimeFor(full).c_str(), static_cast<long long>(st.st_size));
        send(client, hdr, hl, MSG_NOSIGNAL);
        char buf[16384]; ssize_t r;
        while ((r = read(fd, buf, sizeof(buf))) > 0) { ssize_t sent = 0; while (sent < r) { ssize_t s = send(client, buf + sent, r - sent, MSG_NOSIGNAL); if (s <= 0) { close(fd); return; } sent += s; } }
        close(fd);
    }
};

static bool isTextExtForGrep(const std::string& name) {
    static const char* exts[] = {".txt",".html",".htm",".css",".scss",".js",".ts",".jsx",".tsx",".php",".py",".java",".kt",".c",".cpp",".h",".hpp",".xml",".json",".geojson",".md",".sql",".sh",".yml",".yaml",".conf",".ini",".env",".gradle",".htaccess",".svg"};
    for (const char* e : exts) { size_t el = strlen(e); if (name.size() >= el && strcasecmp(name.c_str() + name.size() - el, e) == 0) return true; }
    return false;
}
static std::string grepFolderCpp(const std::string& rootDir, const std::string& query, bool caseSensitive, int maxMatches) {
    if (query.empty()) return "";
    std::string qLow = query; if (!caseSensitive) for (char& c : qLow) c = static_cast<char>(tolower(static_cast<unsigned char>(c)));
    std::vector<std::string> q{rootDir}; std::string out; int matches = 0, visited = 0;
    while (!q.empty() && matches < maxMatches && visited < 4000) {
        std::string cur = std::move(q.back()); q.pop_back(); DIR* dp = opendir(cur.c_str()); if (!dp) continue; visited++;
        struct dirent* ent;
        while ((ent = readdir(dp)) != nullptr && matches < maxMatches) {
            if (strcmp(ent->d_name, ".") == 0 || strcmp(ent->d_name, "..") == 0) continue;
            std::string name(ent->d_name), full = cur + "/" + name; struct stat st{}; if (lstat(full.c_str(), &st) != 0) continue;
            if (S_ISDIR(st.st_mode)) { if (name != ".git" && name != "build" && name != "node_modules" && name != "Android") q.push_back(full); }
            else if (S_ISREG(st.st_mode) && st.st_size > 0 && st.st_size <= 4 * 1024 * 1024 && isTextExtForGrep(name)) {
                MappedReadOnly f; if (!f.map(full.c_str()) || f.size == 0) continue;
                const char* d = reinterpret_cast<const char*>(f.data); size_t line = 1, ls = 0;
                for (size_t i = 0; i <= f.size && matches < maxMatches; i++) {
                    if (i == f.size || d[i] == '\n') {
                        size_t len = i - ls;
                        if (len >= query.size() && len <= 4096) {
                            std::string seg(d + ls, len); bool hit = false;
                            if (caseSensitive) hit = (seg.find(query) != std::string::npos);
                            else { std::string low = seg; for (char& c : low) c = static_cast<char>(tolower(static_cast<unsigned char>(c))); hit = (low.find(qLow) != std::string::npos); }
                            if (hit) { for (char& ch : seg) if (ch == '\t' || ch == '\r') ch = ' '; if (seg.size() > 140) seg = seg.substr(0, 140) + "..."; out.append(full); out.push_back('\t'); out.append(std::to_string(line)); out.push_back('\t'); out.append(seg); out.push_back('\n'); matches++; }
                        }
                        line++; ls = i + 1;
                    }
                }
            }
        }
        closedir(dp);
    }
    return out;
}
static std::string getLocalWifiIpCpp() {
    int fd = socket(AF_INET, SOCK_DGRAM, 0); if (fd < 0) return "127.0.0.1";
    struct ifconf ifc{}; char buf[2048]; ifc.ifc_len = sizeof(buf); ifc.ifc_buf = buf; std::string res = "127.0.0.1";
    if (ioctl(fd, SIOCGIFCONF, &ifc) == 0) {
        struct ifreq* ifr = ifc.ifc_req; int n = ifc.ifc_len / sizeof(struct ifreq);
        for (int i = 0; i < n; i++) { struct sockaddr_in* sa = reinterpret_cast<struct sockaddr_in*>(&ifr[i].ifr_addr); if (sa->sin_family == AF_INET) { std::string ip = inet_ntoa(sa->sin_addr); if (ip != "127.0.0.1" && ip.rfind("169.254.", 0) != 0) { res = ip; break; } } }
    }
    close(fd); return res;
}

static jlongArray pairToLongArr(JNIEnv* env, std::pair<size_t, size_t> p) {
    jlongArray arr = env->NewLongArray(2);
    if (arr) { jlong buf[2] = {static_cast<jlong>(p.first), static_cast<jlong>(p.second)}; env->SetLongArrayRegion(arr, 0, 2, buf); }
    return arr;
}

static FileEngine gEngine;
static LocalHttpServer gHttpServer;

} // namespace

extern "C" {
JNIEXPORT jint JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeInspectFileType(JNIEnv* env, jobject, jstring jp) { if (!jp) return 0; const char* p = env->GetStringUTFChars(jp, nullptr); int r = inspectFileEncoding(p); env->ReleaseStringUTFChars(jp, p); return r; }
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeOpenFile(JNIEnv* env, jobject, jstring jp) { if (!jp) return JNI_FALSE; const char* p = env->GetStringUTFChars(jp, nullptr); bool ok = gEngine.openFile(p, -1); env->ReleaseStringUTFChars(jp, p); return ok ? JNI_TRUE : JNI_FALSE; }
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeOpenFileWithEncoding(JNIEnv* env, jobject, jstring jp, jint enc) { if (!jp) return JNI_FALSE; const char* p = env->GetStringUTFChars(jp, nullptr); bool ok = gEngine.openFile(p, static_cast<int>(enc)); env->ReleaseStringUTFChars(jp, p); return ok ? JNI_TRUE : JNI_FALSE; }
JNIEXPORT void JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeCloseFile(JNIEnv*, jobject) { gEngine.closeFile(); }
JNIEXPORT jlong JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeGetLineCount(JNIEnv*, jobject) { return static_cast<jlong>(gEngine.getLineCount()); }
JNIEXPORT jlong JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeGetLineLength(JNIEnv*, jobject, jlong i) { return (i < 0) ? 0 : static_cast<jlong>(gEngine.getLineLength(static_cast<size_t>(i))); }
JNIEXPORT jlong JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeGetMaxLineLengthInRange(JNIEnv*, jobject, jlong s, jlong c) { return (s < 0 || c <= 0) ? 0 : static_cast<jlong>(gEngine.getMaxLineLengthInRange(static_cast<size_t>(s), static_cast<size_t>(c))); }
JNIEXPORT jlong JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeGetFileSize(JNIEnv*, jobject) { return static_cast<jlong>(gEngine.getFileSize()); }
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeIsCrlf(JNIEnv*, jobject) { return gEngine.isCrlf() ? JNI_TRUE : JNI_FALSE; }
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeConvertLineEndings(JNIEnv*, jobject, jboolean toCrlf) { return gEngine.convertLineEndings(toCrlf == JNI_TRUE) ? JNI_TRUE : JNI_FALSE; }
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeUndo(JNIEnv*, jobject) { return gEngine.undo() ? JNI_TRUE : JNI_FALSE; }
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeRedo(JNIEnv*, jobject) { return gEngine.redo() ? JNI_TRUE : JNI_FALSE; }
JNIEXPORT jbyteArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeGetLine(JNIEnv* env, jobject, jlong i) { return (i < 0) ? nullptr : strToByteArray(env, gEngine.getLine(static_cast<size_t>(i))); }
JNIEXPORT jobjectArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeGetViewportLines(JNIEnv* env, jobject, jlong s, jlong c) {
    if (s < 0 || c <= 0) return nullptr;
    auto lines = gEngine.getViewportLines(static_cast<size_t>(s), static_cast<size_t>(c));
    jclass byteArrCls = env->FindClass("[B");
    jobjectArray arr = env->NewObjectArray(static_cast<jsize>(lines.size()), byteArrCls, nullptr);
    for (size_t i = 0; i < lines.size(); i++) {
        jbyteArray jb = strToByteArray(env, lines[i]);
        env->SetObjectArrayElement(arr, static_cast<jsize>(i), jb);
        env->DeleteLocalRef(jb);
    }
    return arr;
}
JNIEXPORT jintArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeTokenizeViewport(JNIEnv* env, jobject, jlong s, jlong c, jint langMode) {
    if (s < 0 || c <= 0) return env->NewIntArray(0);
    auto toks = gEngine.tokenizeViewport(static_cast<size_t>(s), static_cast<size_t>(c), static_cast<int>(langMode));
    jintArray arr = env->NewIntArray(static_cast<jsize>(toks.size()));
    if (arr && !toks.empty()) env->SetIntArrayRegion(arr, 0, static_cast<jsize>(toks.size()), reinterpret_cast<const jint*>(toks.data()));
    return arr;
}
JNIEXPORT jlongArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeInsertAt(JNIEnv* env, jobject, jlong ln, jlong col, jbyteArray jUtf8) {
    if (ln < 0 || col < 0 || !jUtf8) return pairToLongArr(env, {0, 0});
    jsize l = env->GetArrayLength(jUtf8); std::string txt(l, '\0'); if (l > 0) env->GetByteArrayRegion(jUtf8, 0, l, reinterpret_cast<jbyte*>(&txt[0]));
    return pairToLongArr(env, gEngine.insertAt(static_cast<size_t>(ln), static_cast<size_t>(col), txt));
}
JNIEXPORT jlongArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeDeleteRange(JNIEnv* env, jobject, jlong sL, jlong sC, jlong eL, jlong eC) {
    return pairToLongArr(env, gEngine.deleteRange(static_cast<size_t>(std::max<jlong>(0, sL)), static_cast<size_t>(std::max<jlong>(0, sC)), static_cast<size_t>(std::max<jlong>(0, eL)), static_cast<size_t>(std::max<jlong>(0, eC))));
}
JNIEXPORT jbyteArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeCopyRange(JNIEnv* env, jobject, jlong sL, jlong sC, jlong eL, jlong eC) {
    return strToByteArray(env, gEngine.copyRange(static_cast<size_t>(std::max<jlong>(0, sL)), static_cast<size_t>(std::max<jlong>(0, sC)), static_cast<size_t>(std::max<jlong>(0, eL)), static_cast<size_t>(std::max<jlong>(0, eC))));
}
JNIEXPORT jlongArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeCutRange(JNIEnv* env, jobject, jlong sL, jlong sC, jlong eL, jlong eC) {
    std::string sysOut;
    return pairToLongArr(env, gEngine.cutRange(static_cast<size_t>(std::max<jlong>(0, sL)), static_cast<size_t>(std::max<jlong>(0, sC)), static_cast<size_t>(std::max<jlong>(0, eL)), static_cast<size_t>(std::max<jlong>(0, eC)), sysOut));
}
JNIEXPORT jlongArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativePasteAt(JNIEnv* env, jobject, jlong sL, jlong sC, jlong eL, jlong eC, jboolean useCpp, jbyteArray jFallback) {
    std::string fb;
    if (jFallback) { jsize l = env->GetArrayLength(jFallback); fb.resize(l); if (l > 0) env->GetByteArrayRegion(jFallback, 0, l, reinterpret_cast<jbyte*>(&fb[0])); }
    return pairToLongArr(env, gEngine.pasteAt(static_cast<size_t>(std::max<jlong>(0, sL)), static_cast<size_t>(std::max<jlong>(0, sC)), static_cast<size_t>(std::max<jlong>(0, eL)), static_cast<size_t>(std::max<jlong>(0, eC)), useCpp == JNI_TRUE, fb));
}
JNIEXPORT jbyteArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeGetLinesRange(JNIEnv* env, jobject, jlong s, jlong c) { return (s < 0 || c <= 0) ? nullptr : strToByteArray(env, gEngine.getLinesRange(static_cast<size_t>(s), static_cast<size_t>(c))); }
JNIEXPORT jbyteArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeGetSafeLinesWindow(JNIEnv* env, jobject, jlong s, jlong ml, jlong mb) { return (s < 0 || ml <= 0 || mb <= 0) ? nullptr : strToByteArray(env, gEngine.getSafeLinesWindow(static_cast<size_t>(s), static_cast<size_t>(ml), static_cast<size_t>(mb))); }
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeReplaceLine(JNIEnv* env, jobject, jlong i, jbyteArray jc) {
    if (i < 0 || !jc) return JNI_FALSE; jsize l = env->GetArrayLength(jc); std::string c(l, '\0'); if (l > 0) env->GetByteArrayRegion(jc, 0, l, reinterpret_cast<jbyte*>(&c[0]));
    return gEngine.replaceLinesBlock(static_cast<size_t>(i), 1, c) ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeReplaceLinesBlock(JNIEnv* env, jobject, jlong s, jlong cnt, jbyteArray jc) {
    if (s < 0 || cnt <= 0 || !jc) return JNI_FALSE; jsize l = env->GetArrayLength(jc); std::string c(l, '\0'); if (l > 0) env->GetByteArrayRegion(jc, 0, l, reinterpret_cast<jbyte*>(&c[0]));
    return gEngine.replaceLinesBlock(static_cast<size_t>(s), static_cast<size_t>(cnt), c) ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeInsertLineAfter(JNIEnv* env, jobject, jlong i, jbyteArray jc) {
    if (i < 0 || !jc) return JNI_FALSE; jsize l = env->GetArrayLength(jc); std::string c(l, '\0'); if (l > 0) env->GetByteArrayRegion(jc, 0, l, reinterpret_cast<jbyte*>(&c[0]));
    return gEngine.insertNewLineAfter(static_cast<size_t>(i), c) ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeDeleteLine(JNIEnv*, jobject, jlong i) { return (i >= 0 && gEngine.deleteLine(static_cast<size_t>(i))) ? JNI_TRUE : JNI_FALSE; }
JNIEXPORT jbyteArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeCopyAll(JNIEnv* env, jobject) { return strToByteArray(env, gEngine.copyAll()); }
JNIEXPORT jbyteArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeCutAll(JNIEnv* env, jobject) { return strToByteArray(env, gEngine.cutAll()); }
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativePasteCppClip(JNIEnv*, jobject) { return gEngine.pasteClipAtEnd() ? JNI_TRUE : JNI_FALSE; }
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeHasCppClip(JNIEnv*, jobject) { return gEngine.hasCppClipboard() ? JNI_TRUE : JNI_FALSE; }
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeSortOrDedup(JNIEnv*, jobject, jboolean d) { return gEngine.sortOrDedupLines(d == JNI_TRUE) ? JNI_TRUE : JNI_FALSE; }
JNIEXPORT jlong JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeSearchFirst(JNIEnv* env, jobject, jstring jq, jlong s) {
    if (!jq || s < 0) return -1; const char* q = env->GetStringUTFChars(jq, nullptr); long long r = gEngine.searchFirst(q, static_cast<size_t>(s)); env->ReleaseStringUTFChars(jq, q); return static_cast<jlong>(r);
}
JNIEXPORT jlong JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeReplaceAll(JNIEnv* env, jobject, jstring jq, jstring jr) {
    if (!jq || !jr) return 0; const char* q = env->GetStringUTFChars(jq, nullptr); const char* r = env->GetStringUTFChars(jr, nullptr);
    size_t c = gEngine.replaceAll(q, r); env->ReleaseStringUTFChars(jq, q); env->ReleaseStringUTFChars(jr, r); return static_cast<jlong>(c);
}
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeSaveFile(JNIEnv* env, jobject, jstring jp) {
    if (!jp) return JNI_FALSE; const char* p = env->GetStringUTFChars(jp, nullptr); bool ok = gEngine.saveFileWithEncoding(p, 0); env->ReleaseStringUTFChars(jp, p); return ok ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeSaveFileWithEncoding(JNIEnv* env, jobject, jstring jp, jint enc) {
    if (!jp) return JNI_FALSE; const char* p = env->GetStringUTFChars(jp, nullptr); bool ok = gEngine.saveFileWithEncoding(p, static_cast<int>(enc)); env->ReleaseStringUTFChars(jp, p); return ok ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jbyteArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeReadHexChunk(JNIEnv* env, jobject, jstring jp, jlong off, jint rows) {
    if (!jp || off < 0 || rows <= 0) return nullptr; const char* p = env->GetStringUTFChars(jp, nullptr); MappedReadOnly f; bool ok = f.map(p); env->ReleaseStringUTFChars(jp, p);
    if (!ok) return nullptr; size_t st = static_cast<size_t>(off); if (st >= f.size) return strToByteArray(env, "[End of file]");
    size_t mr = static_cast<size_t>(std::min(rows, 128)); std::string out; out.reserve(mr * 80); char lb[128];
    for (size_t r = 0; r < mr && st < f.size; r++) {
        size_t len = std::min<size_t>(16, f.size - st); int pos = snprintf(lb, sizeof(lb), "%08zX: ", st);
        for (size_t i = 0; i < 16; i++) pos += snprintf(lb + pos, sizeof(lb) - pos, (i < len) ? "%02X " : "   ", (i < len) ? f.data[st + i] : 0);
        pos += snprintf(lb + pos, sizeof(lb) - pos, "|");
        for (size_t i = 0; i < len; i++) { unsigned char c = f.data[st + i]; lb[pos++] = (c >= 32 && c <= 126) ? static_cast<char>(c) : '.'; }
        lb[pos++] = '|'; lb[pos++] = '\n'; out.append(lb, pos); st += len;
    }
    return strToByteArray(env, out);
}
JNIEXPORT jstring JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeGetFileStats(JNIEnv* env, jobject, jstring jp) {
    if (!jp) return env->NewStringUTF("Invalid path"); const char* p = env->GetStringUTFChars(jp, nullptr); MappedReadOnly f; bool ok = f.map(p); env->ReleaseStringUTFChars(jp, p);
    if (!ok) return env->NewStringUTF("Cannot open file");
    size_t lines = 1, words = 0; bool inW = false;
    for (size_t i = 0; i < f.size; i++) { unsigned char c = f.data[i]; if (c == '\n') lines++; if (c == ' ' || c == '\n' || c == '\r' || c == '\t') inW = false; else if (!inW) { inW = true; words++; } }
    char buf[160]; snprintf(buf, sizeof(buf), "Size: %zu bytes (%.2f MB)\nLines: %zu\nWords: %zu", f.size, f.size / (1024.0 * 1024.0), lines, words); return env->NewStringUTF(buf);
}
JNIEXPORT jstring JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeCheckBrackets(JNIEnv* env, jobject, jstring jp) {
    if (!jp) return env->NewStringUTF("Invalid path"); const char* p = env->GetStringUTFChars(jp, nullptr); MappedReadOnly f; bool ok = f.map(p); env->ReleaseStringUTFChars(jp, p);
    if (!ok) return env->NewStringUTF("Cannot open file");
    struct Item { char ch; size_t line; }; std::vector<Item> stk; size_t line = 1; bool inStr = false, esc = false;
    for (size_t i = 0; i < f.size; i++) {
        char c = static_cast<char>(f.data[i]); if (c == '\n') { line++; esc = false; continue; } if (esc) { esc = false; continue; }
        if (c == '\\') { esc = true; continue; } if (c == '"') { inStr = !inStr; continue; } if (inStr) continue;
        if (c == '{' || c == '[' || c == '(') stk.push_back({c, line});
        else if (c == '}' || c == ']' || c == ')') {
            if (stk.empty()) { char m[96]; snprintf(m, sizeof(m), "Extra '%c' at line %zu", c, line); return env->NewStringUTF(m); }
            char o = stk.back().ch;
            if ((c == '}' && o != '{') || (c == ']' && o != '[') || (c == ')' && o != '(')) { char m[128]; snprintf(m, sizeof(m), "Mismatch '%c' (L%zu) vs '%c' (L%zu)", o, stk.back().line, c, line); return env->NewStringUTF(m); }
            stk.pop_back();
        }
    }
    if (!stk.empty()) { char m[96]; snprintf(m, sizeof(m), "Unclosed '%c' at line %zu", stk.back().ch, stk.back().line); return env->NewStringUTF(m); }
    return env->NewStringUTF("All brackets {}, [], () are balanced!");
}
JNIEXPORT jstring JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeCompareFiles(JNIEnv* env, jobject, jstring jA, jstring jB) {
    if (!jA || !jB) return env->NewStringUTF("Invalid paths");
    const char* pA = env->GetStringUTFChars(jA, nullptr); const char* pB = env->GetStringUTFChars(jB, nullptr);
    MappedReadOnly fA, fB; bool okA = fA.map(pA), okB = fB.map(pB); env->ReleaseStringUTFChars(jA, pA); env->ReleaseStringUTFChars(jB, pB);
    if (!okA || !okB) return env->NewStringUTF("Failed to open files");
    size_t minLen = std::min(fA.size, fB.size), line = 1;
    for (size_t i = 0; i < minLen; i++) {
        if (fA.data[i] != fB.data[i]) { char m[160]; snprintf(m, sizeof(m), "Diff at Line %zu (Byte %zu)\nA: %zu B | B: %zu B", line, i, fA.size, fB.size); return env->NewStringUTF(m); }
        if (fA.data[i] == '\n') line++;
    }
    if (fA.size != fB.size) { char m[140]; snprintf(m, sizeof(m), "Sizes differ at Line %zu\nA: %zu B | B: %zu B", line, fA.size, fB.size); return env->NewStringUTF(m); }
    return env->NewStringUTF("Both files are 100% identical!");
}
JNIEXPORT jbyteArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeComputeVisualDiff(JNIEnv* env, jobject, jstring jA, jstring jB) {
    if (!jA || !jB) return nullptr; const char* pA = env->GetStringUTFChars(jA, nullptr); const char* pB = env->GetStringUTFChars(jB, nullptr);
    std::string res = diffFilesCpp(pA, pB); env->ReleaseStringUTFChars(jA, pA); env->ReleaseStringUTFChars(jB, pB); return strToByteArray(env, res);
}
JNIEXPORT jbyteArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeFormatCode(JNIEnv* env, jobject, jbyteArray jt, jboolean isJson) {
    if (!jt) return nullptr; jsize l = env->GetArrayLength(jt); std::string s(l, '\0'); if (l > 0) env->GetByteArrayRegion(jt, 0, l, reinterpret_cast<jbyte*>(&s[0]));
    return strToByteArray(env, isJson ? formatJsonCpp(s, false) : formatHtmlCpp(s, false));
}
JNIEXPORT jbyteArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeFormatCodeLang(JNIEnv* env, jobject, jbyteArray jt, jint mode, jboolean minF) {
    if (!jt) return nullptr; jsize l = env->GetArrayLength(jt); std::string s(l, '\0'); if (l > 0) env->GetByteArrayRegion(jt, 0, l, reinterpret_cast<jbyte*>(&s[0]));
    bool mf = (minF == JNI_TRUE); std::string out;
    if (mode == 0) out = formatJsonCpp(s, mf); else if (mode == 1) out = formatHtmlCpp(s, mf);
    else if (mode == 2) out = formatCssCpp(s, mf); else if (mode == 4) out = formatSqlCpp(s); else out = formatCStyleCpp(s);
    return strToByteArray(env, out);
}
JNIEXPORT jbyteArray JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeGrepFolder(JNIEnv* env, jobject, jstring jD, jstring jQ, jboolean cs, jint maxM) {
    if (!jD || !jQ) return nullptr; const char* d = env->GetStringUTFChars(jD, nullptr); const char* q = env->GetStringUTFChars(jQ, nullptr);
    std::string res = grepFolderCpp(d, q, cs == JNI_TRUE, static_cast<int>(maxM)); env->ReleaseStringUTFChars(jD, d); env->ReleaseStringUTFChars(jQ, q);
    return strToByteArray(env, res);
}
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeStartHttpServer(JNIEnv* env, jobject, jstring jD, jint p) {
    if (!jD) return JNI_FALSE; const char* d = env->GetStringUTFChars(jD, nullptr); bool ok = gHttpServer.start(d, p, false); env->ReleaseStringUTFChars(jD, d); return ok ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeStartHttpServerEx(JNIEnv* env, jobject, jstring jD, jint p, jboolean lan) {
    if (!jD) return JNI_FALSE; const char* d = env->GetStringUTFChars(jD, nullptr); bool ok = gHttpServer.start(d, p, lan == JNI_TRUE); env->ReleaseStringUTFChars(jD, d); return ok ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jstring JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeGetLocalIp(JNIEnv* env, jobject) { return env->NewStringUTF(getLocalWifiIpCpp().c_str()); }
JNIEXPORT void JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeStopHttpServer(JNIEnv*, jobject) { gHttpServer.stop(); }
JNIEXPORT jboolean JNICALL Java_com_zihad_fileeditor_NativeEngine_nativeIsHttpServerRunning(JNIEnv*, jobject) { return gHttpServer.isRunning() ? JNI_TRUE : JNI_FALSE; }
}
