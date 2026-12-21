#ifndef CBVAULT_H
#define CBVAULT_H

#include <cstdint>
#include <cstddef>
#include <string>
#include <vector>
#include <mutex>

// External Zig & Rust native symbols linked into libcbvault.so
extern "C" {
    void zig_l2_normalize_matrix(float* ptr, uint32_t token_count, uint32_t dim);
    int32_t zig_find_tool_call(const uint8_t* buf, size_t len);
    uint64_t rust_hash_content(const uint8_t* ptr, size_t len);
    char* rust_extract_balanced_json(const char* raw_ptr);
    void rust_free_string(char* ptr);
}

namespace cbvault {

constexpr char MAGIC[8] = {'C', 'B', 'V', 'L', 'T', '0', '0', '2'};
constexpr uint32_t FORMAT_VERSION = 2;
constexpr size_t NEON_ALIGNMENT = 16;

enum EntryFlags : uint32_t {
    FLAG_ACTIVE  = 1 << 0,
    FLAG_PINNED  = 1 << 1,
    FLAG_LOCKED  = 1 << 2,
    FLAG_DELETED = 1 << 3
};

#pragma pack(push, 1)
struct FileHeader {
    char     magic[8];          // "CBVLT002"
    uint32_t version;           // 2
    uint16_t vector_dim;        // 128 for LFM2.5-ColBERT-350M
    uint16_t reserved_pad;      // Alignment padding
    uint64_t record_count;      // Total blocks (active + deleted)
    uint64_t active_count;      // Active blocks
    uint64_t index_offset;      // Byte offset of footer index table
    uint64_t created_epoch_ms;  // Creation timestamp
    uint8_t  reserved[16];      // Reserved for future flags
};

// 48-byte aligned block header with Rust FNV-1a content hash
struct BlockHeader {
    uint64_t entry_id;          // Monotonic unique ID
    uint64_t timestamp_ms;      // Write timestamp
    uint64_t content_hash;      // 64-bit hash from rust_hash_content
    uint32_t flags;             // EntryFlags bitmask
    uint32_t title_len;         // Exact UTF-8 byte length of title
    uint32_t body_len;          // Exact UTF-8 byte length of body (zero truncation)
    uint32_t token_count;       // T: number of token vectors in matrix
    uint32_t matrix_byte_len;   // Padded byte length of [T x D] float32 matrix
    uint32_t total_block_bytes; // Full 16-byte aligned size of this entire block
};
#pragma pack(pop)

static_assert(sizeof(FileHeader) == 64, "FileHeader must be 64 bytes");
static_assert(sizeof(BlockHeader) == 48, "BlockHeader must be 48 bytes");

struct IndexEntry {
    uint64_t entry_id;
    uint64_t content_hash;
    uint64_t file_offset;
    uint32_t total_block_bytes;
    uint32_t flags;
    std::string title;
};

struct VaultRecord {
    uint64_t entry_id;
    uint64_t timestamp_ms;
    uint64_t content_hash;
    uint32_t flags;
    std::string title;
    std::string body;
};

struct SearchHit {
    uint64_t entry_id;
    float    maxsim_score;
    uint32_t flags;
    std::string title;
    std::string body;
};

class VaultEngine {
public:
    VaultEngine();
    ~VaultEngine();

    bool open(const std::string& file_path, uint16_t vector_dim = 128);
    void close();

    uint64_t appendEntry(
        const std::string& title,
        const std::string& body,
        const float* token_embeddings,
        uint32_t token_count,
        uint32_t flags = FLAG_ACTIVE
    );

    uint64_t updateEntry(
        uint64_t old_entry_id,
        const std::string& new_title,
        const std::string& new_body,
        const float* token_embeddings,
        uint32_t token_count,
        uint32_t new_flags = FLAG_ACTIVE
    );

    bool deleteEntry(uint64_t entry_id);
    bool setFlags(uint64_t entry_id, uint32_t flags);

    bool getById(uint64_t entry_id, VaultRecord& out_record) const;
    bool getByTitle(const std::string& title, VaultRecord& out_record) const;
    std::vector<IndexEntry> listActiveIndex() const;

    std::vector<SearchHit> searchMaxSim(
        const float* query_embeddings,
        uint32_t query_tokens,
        uint32_t top_k = 5
    ) const;

    uint16_t vectorDim() const { return header_.vector_dim; }
    uint64_t activeCount() const { return header_.active_count; }

private:
    std::string path_;
    int fd_ = -1;
    uint8_t* mapped_ptr_ = nullptr;
    size_t mapped_size_ = 0;
    FileHeader header_{};
    std::vector<IndexEntry> index_;
    mutable std::mutex mtx_;

    bool remapFile();
    void unmapFile();
    bool rebuildIndexFromBlocks();
    bool writeFooterIndex();
    static size_t alignUp(size_t value, size_t alignment);
    static uint64_t nowMs();

    static float computeMaxSimNEON(
        const float* query,
        uint32_t q_tokens,
        const float* doc,
        uint32_t d_tokens,
        uint32_t dim
    );
};

} // namespace cbvault

// Global thread-safe engine instance shared between Flutter (dart:ffi) and Kotlin (JNI)
extern cbvault::VaultEngine g_vault;

// C-ABI exports for Flutter dart:ffi (and direct C callers)
extern "C" {
    bool cbvault_open(const char* path, uint16_t vector_dim);
    void cbvault_close();
    uint64_t cbvault_append(const char* title, const char* body, const float* embeddings, uint32_t token_count, uint32_t flags);
    uint64_t cbvault_update(uint64_t old_id, const char* title, const char* body, const float* embeddings, uint32_t token_count, uint32_t flags);
    bool cbvault_delete(uint64_t entry_id);
    bool cbvault_set_flags(uint64_t entry_id, uint32_t flags);
    char* cbvault_get_by_title(const char* title);
    char* cbvault_list_keys();
    char* cbvault_search_maxsim(const float* query_embeddings, uint32_t query_tokens, uint32_t top_k);
    void cbvault_free_string(char* ptr);
}

#endif // CBVAULT_H
