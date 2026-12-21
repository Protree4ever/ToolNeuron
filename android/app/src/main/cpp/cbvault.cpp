#include "cbvault.h"

#include <fcntl.h>
#include <unistd.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <cstring>
#include <cstdlib>
#include <cstdio>
#include <cmath>
#include <chrono>
#include <algorithm>
#include <limits>
#include <sstream>

#if defined(__ARM_NEON) || defined(__ARM_NEON__)
#include <arm_neon.h>
#endif

cbvault::VaultEngine g_vault;

namespace cbvault {

VaultEngine::VaultEngine() = default;

VaultEngine::~VaultEngine() {
    close();
}

size_t VaultEngine::alignUp(size_t value, size_t alignment) {
    return (value + alignment - 1) & ~(alignment - 1);
}

uint64_t VaultEngine::nowMs() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(system_clock::now().time_since_epoch()).count();
}

void VaultEngine::unmapFile() {
    if (mapped_ptr_ != nullptr && mapped_ptr_ != MAP_FAILED) {
        munmap(mapped_ptr_, mapped_size_);
    }
    mapped_ptr_ = nullptr;
    mapped_size_ = 0;
}

bool VaultEngine::remapFile() {
    unmapFile();
    if (fd_ < 0) return false;

    struct stat st{};
    if (fstat(fd_, &st) != 0 || st.st_size < static_cast<off_t>(sizeof(FileHeader))) {
        return false;
    }

    mapped_size_ = static_cast<size_t>(st.st_size);
    void* ptr = mmap(nullptr, mapped_size_, PROT_READ | PROT_WRITE, MAP_SHARED, fd_, 0);
    if (ptr == MAP_FAILED) {
        mapped_ptr_ = nullptr;
        mapped_size_ = 0;
        return false;
    }

    madvise(ptr, mapped_size_, MADV_RANDOM);
    mapped_ptr_ = static_cast<uint8_t*>(ptr);
    std::memcpy(&header_, mapped_ptr_, sizeof(FileHeader));
    return true;
}

bool VaultEngine::open(const std::string& file_path, uint16_t vector_dim) {
    std::lock_guard<std::mutex> lock(mtx_);
    close();

    path_ = file_path;
    fd_ = ::open(path_.c_str(), O_RDWR | O_CREAT, 0600);
    if (fd_ < 0) return false;

    struct stat st{};
    if (fstat(fd_, &st) != 0) {
        close();
        return false;
    }

    if (st.st_size == 0) {
        std::memset(&header_, 0, sizeof(FileHeader));
        std::memcpy(header_.magic, MAGIC, 8);
        header_.version = FORMAT_VERSION;
        header_.vector_dim = vector_dim;
        header_.record_count = 0;
        header_.active_count = 0;
        header_.index_offset = sizeof(FileHeader);
        header_.created_epoch_ms = nowMs();

        if (write(fd_, &header_, sizeof(FileHeader)) != sizeof(FileHeader)) {
            close();
            return false;
        }
        fsync(fd_);
    }

    if (!remapFile()) {
        close();
        return false;
    }

    if (std::memcmp(header_.magic, MAGIC, 8) != 0 || header_.version != FORMAT_VERSION) {
        close();
        return false;
    }

    return rebuildIndexFromBlocks();
}

void VaultEngine::close() {
    unmapFile();
    if (fd_ >= 0) {
        ::close(fd_);
        fd_ = -1;
    }
    index_.clear();
}

bool VaultEngine::rebuildIndexFromBlocks() {
    index_.clear();
    if (!mapped_ptr_ || mapped_size_ < sizeof(FileHeader)) return false;

    size_t offset = sizeof(FileHeader);
    const size_t data_end = (header_.index_offset >= sizeof(FileHeader) && header_.index_offset <= mapped_size_)
                            ? static_cast<size_t>(header_.index_offset)
                            : mapped_size_;

    uint64_t active = 0;
    uint64_t total = 0;

    while (offset + sizeof(BlockHeader) <= data_end) {
        BlockHeader bh{};
        std::memcpy(&bh, mapped_ptr_ + offset, sizeof(BlockHeader));

        if (bh.total_block_bytes < sizeof(BlockHeader) || offset + bh.total_block_bytes > data_end) {
            break;
        }

        const char* title_ptr = reinterpret_cast<const char*>(mapped_ptr_ + offset + sizeof(BlockHeader));
        std::string title(title_ptr, bh.title_len);

        IndexEntry entry{};
        entry.entry_id = bh.entry_id;
        entry.content_hash = bh.content_hash;
        entry.file_offset = offset;
        entry.total_block_bytes = bh.total_block_bytes;
        entry.flags = bh.flags;
        entry.title = std::move(title);

        index_.push_back(std::move(entry));
        total++;
        if ((bh.flags & FLAG_ACTIVE) && !(bh.flags & FLAG_DELETED)) {
            active++;
        }

        offset += bh.total_block_bytes;
    }

    header_.record_count = total;
    header_.active_count = active;
    header_.index_offset = offset;
    std::memcpy(mapped_ptr_, &header_, sizeof(FileHeader));
    return true;
}

bool VaultEngine::writeFooterIndex() {
    if (fd_ < 0) return false;
    if (lseek(fd_, static_cast<off_t>(header_.index_offset), SEEK_SET) < 0) return false;

    uint64_t count = index_.size();
    if (write(fd_, &count, sizeof(uint64_t)) != sizeof(uint64_t)) return false;

    for (const auto& item : index_) {
        uint32_t title_bytes = static_cast<uint32_t>(item.title.size());
        write(fd_, &item.entry_id, sizeof(uint64_t));
        write(fd_, &item.content_hash, sizeof(uint64_t));
        write(fd_, &item.file_offset, sizeof(uint64_t));
        write(fd_, &item.total_block_bytes, sizeof(uint32_t));
        write(fd_, &item.flags, sizeof(uint32_t));
        write(fd_, &title_bytes, sizeof(uint32_t));
        if (title_bytes > 0) {
            write(fd_, item.title.data(), title_bytes);
        }
    }

    off_t end_pos = lseek(fd_, 0, SEEK_CUR);
    if (end_pos > 0) {
        ftruncate(fd_, end_pos);
    }
    fsync(fd_);
    return remapFile();
}

uint64_t VaultEngine::appendEntry(
    const std::string& title,
    const std::string& body,
    const float* token_embeddings,
    uint32_t token_count,
    uint32_t flags
) {
    std::lock_guard<std::mutex> lock(mtx_);
    if (fd_ < 0) return 0;

    // Rust computes deterministic 64-bit content hash over body
    const uint64_t hash = body.empty()
        ? 0ULL
        : rust_hash_content(reinterpret_cast<const uint8_t*>(body.data()), body.size());

    const uint64_t new_id = header_.record_count + 1;
    const uint32_t dim = header_.vector_dim;

    const size_t raw_text_bytes = title.size() + body.size();
    const size_t header_plus_text = sizeof(BlockHeader) + raw_text_bytes;
    const size_t matrix_offset_in_block = alignUp(header_plus_text, NEON_ALIGNMENT);
    const size_t text_pad_bytes = matrix_offset_in_block - header_plus_text;

    const size_t raw_matrix_bytes = static_cast<size_t>(token_count) * dim * sizeof(float);
    const size_t aligned_matrix_bytes = alignUp(raw_matrix_bytes, NEON_ALIGNMENT);
    const size_t total_block_bytes = matrix_offset_in_block + aligned_matrix_bytes;

    BlockHeader bh{};
    bh.entry_id = new_id;
    bh.timestamp_ms = nowMs();
    bh.content_hash = hash;
    bh.flags = (flags | FLAG_ACTIVE) & ~FLAG_DELETED;
    bh.title_len = static_cast<uint32_t>(title.size());
    bh.body_len = static_cast<uint32_t>(body.size());
    bh.token_count = token_count;
    bh.matrix_byte_len = static_cast<uint32_t>(aligned_matrix_bytes);
    bh.total_block_bytes = static_cast<uint32_t>(total_block_bytes);

    std::vector<uint8_t> block_buf(total_block_bytes, 0);
    std::memcpy(block_buf.data(), &bh, sizeof(BlockHeader));

    size_t cursor = sizeof(BlockHeader);
    if (!title.empty()) {
        std::memcpy(block_buf.data() + cursor, title.data(), title.size());
        cursor += title.size();
    }
    if (!body.empty()) {
        std::memcpy(block_buf.data() + cursor, body.data(), body.size());
        cursor += body.size();
    }
    cursor += text_pad_bytes;

    if (token_embeddings != nullptr && raw_matrix_bytes > 0) {
        float* dst_matrix = reinterpret_cast<float*>(block_buf.data() + cursor);
        std::memcpy(dst_matrix, token_embeddings, raw_matrix_bytes);
        // Zig SIMD normalizes all token vectors in-place before writing to flash
        zig_l2_normalize_matrix(dst_matrix, token_count, dim);
    }

    const uint64_t write_offset = header_.index_offset;
    if (lseek(fd_, static_cast<off_t>(write_offset), SEEK_SET) < 0) return 0;
    if (write(fd_, block_buf.data(), total_block_bytes) != static_cast<ssize_t>(total_block_bytes)) {
        return 0;
    }

    header_.record_count = new_id;
    header_.active_count += 1;
    header_.index_offset = write_offset + total_block_bytes;

    lseek(fd_, 0, SEEK_SET);
    write(fd_, &header_, sizeof(FileHeader));

    IndexEntry idx{};
    idx.entry_id = new_id;
    idx.content_hash = hash;
    idx.file_offset = write_offset;
    idx.total_block_bytes = static_cast<uint32_t>(total_block_bytes);
    idx.flags = bh.flags;
    idx.title = title;
    index_.push_back(std::move(idx));

    if (!writeFooterIndex()) return 0;
    return new_id;
}

bool VaultEngine::deleteEntry(uint64_t entry_id) {
    std::lock_guard<std::mutex> lock(mtx_);
    if (!mapped_ptr_) return false;

    for (auto& item : index_) {
        if (item.entry_id == entry_id) {
            if (item.flags & FLAG_LOCKED) return false;
            if (item.flags & FLAG_DELETED) return true;

            item.flags = (item.flags & ~FLAG_ACTIVE) | FLAG_DELETED;
            BlockHeader bh{};
            std::memcpy(&bh, mapped_ptr_ + item.file_offset, sizeof(BlockHeader));
            bh.flags = item.flags;
            std::memcpy(mapped_ptr_ + item.file_offset, &bh, sizeof(BlockHeader));

            if (header_.active_count > 0) header_.active_count -= 1;
            std::memcpy(mapped_ptr_, &header_, sizeof(FileHeader));
            msync(mapped_ptr_, mapped_size_, MS_SYNC);
            return true;
        }
    }
    return false;
}

uint64_t VaultEngine::updateEntry(
    uint64_t old_entry_id,
    const std::string& new_title,
    const std::string& new_body,
    const float* token_embeddings,
    uint32_t token_count,
    uint32_t new_flags
) {
    {
        std::lock_guard<std::mutex> lock(mtx_);
        for (const auto& item : index_) {
            if (item.entry_id == old_entry_id && (item.flags & FLAG_LOCKED)) {
                return 0;
            }
        }
    }
    uint64_t created_id = appendEntry(new_title, new_body, token_embeddings, token_count, new_flags);
    if (created_id != 0) {
        deleteEntry(old_entry_id);
    }
    return created_id;
}

bool VaultEngine::setFlags(uint64_t entry_id, uint32_t flags) {
    std::lock_guard<std::mutex> lock(mtx_);
    if (!mapped_ptr_) return false;

    for (auto& item : index_) {
        if (item.entry_id == entry_id) {
            item.flags = flags;
            BlockHeader bh{};
            std::memcpy(&bh, mapped_ptr_ + item.file_offset, sizeof(BlockHeader));
            bh.flags = flags;
            std::memcpy(mapped_ptr_ + item.file_offset, &bh, sizeof(BlockHeader));
            msync(mapped_ptr_ + item.file_offset, sizeof(BlockHeader), MS_SYNC);
            return true;
        }
    }
    return false;
}

bool VaultEngine::getById(uint64_t entry_id, VaultRecord& out_record) const {
    std::lock_guard<std::mutex> lock(mtx_);
    if (!mapped_ptr_) return false;

    for (const auto& item : index_) {
        if (item.entry_id == entry_id && !(item.flags & FLAG_DELETED)) {
            BlockHeader bh{};
            std::memcpy(&bh, mapped_ptr_ + item.file_offset, sizeof(BlockHeader));

            const char* title_ptr = reinterpret_cast<const char*>(
                mapped_ptr_ + item.file_offset + sizeof(BlockHeader)
            );
            const char* body_ptr = title_ptr + bh.title_len;

            out_record.entry_id = bh.entry_id;
            out_record.timestamp_ms = bh.timestamp_ms;
            out_record.content_hash = bh.content_hash;
            out_record.flags = bh.flags;
            out_record.title.assign(title_ptr, bh.title_len);
            out_record.body.assign(body_ptr, bh.body_len);
            return true;
        }
    }
    return false;
}

bool VaultEngine::getByTitle(const std::string& title, VaultRecord& out_record) const {
    std::lock_guard<std::mutex> lock(mtx_);
    if (!mapped_ptr_) return false;

    for (auto it = index_.rbegin(); it != index_.rend(); ++it) {
        if (!(it->flags & FLAG_DELETED) && it->title == title) {
            BlockHeader bh{};
            std::memcpy(&bh, mapped_ptr_ + it->file_offset, sizeof(BlockHeader));

            const char* title_ptr = reinterpret_cast<const char*>(
                mapped_ptr_ + it->file_offset + sizeof(BlockHeader)
            );
            const char* body_ptr = title_ptr + bh.title_len;

            out_record.entry_id = bh.entry_id;
            out_record.timestamp_ms = bh.timestamp_ms;
            out_record.content_hash = bh.content_hash;
            out_record.flags = bh.flags;
            out_record.title.assign(title_ptr, bh.title_len);
            out_record.body.assign(body_ptr, bh.body_len);
            return true;
        }
    }
    return false;
}

std::vector<IndexEntry> VaultEngine::listActiveIndex() const {
    std::lock_guard<std::mutex> lock(mtx_);
    std::vector<IndexEntry> result;
    result.reserve(header_.active_count);
    for (const auto& item : index_) {
        if ((item.flags & FLAG_ACTIVE) && !(item.flags & FLAG_DELETED)) {
            result.push_back(item);
        }
    }
    return result;
}

float VaultEngine::computeMaxSimNEON(
    const float* query,
    uint32_t q_tokens,
    const float* doc,
    uint32_t d_tokens,
    uint32_t dim
) {
    if (!query || !doc || q_tokens == 0 || d_tokens == 0 || dim == 0) return 0.0f;

    float total_score = 0.0f;

    for (uint32_t qi = 0; qi < q_tokens; ++qi) {
        const float* q_vec = query + static_cast<size_t>(qi) * dim;
        float max_sim = -std::numeric_limits<float>::infinity();

        for (uint32_t di = 0; di < d_tokens; ++di) {
            const float* d_vec = doc + static_cast<size_t>(di) * dim;
            float dot = 0.0f;

#if defined(__ARM_NEON) || defined(__ARM_NEON__)
            float32x4_t acc0 = vdupq_n_f32(0.0f);
            float32x4_t acc1 = vdupq_n_f32(0.0f);
            uint32_t k = 0;

            for (; k + 8 <= dim; k += 8) {
                float32x4_t q0 = vld1q_f32(q_vec + k);
                float32x4_t d0 = vld1q_f32(d_vec + k);
                acc0 = vfmaq_f32(acc0, q0, d0);

                float32x4_t q1 = vld1q_f32(q_vec + k + 4);
                float32x4_t d1 = vld1q_f32(d_vec + k + 4);
                acc1 = vfmaq_f32(acc1, q1, d1);
            }
            for (; k + 4 <= dim; k += 4) {
                float32x4_t q0 = vld1q_f32(q_vec + k);
                float32x4_t d0 = vld1q_f32(d_vec + k);
                acc0 = vfmaq_f32(acc0, q0, d0);
            }
            float32x4_t sum_vec = vaddq_f32(acc0, acc1);
            dot = vaddvq_f32(sum_vec);

            for (; k < dim; ++k) {
                dot += q_vec[k] * d_vec[k];
            }
#else
            for (uint32_t k = 0; k < dim; ++k) {
                dot += q_vec[k] * d_vec[k];
            }
#endif
            if (dot > max_sim) {
                max_sim = dot;
            }
        }
        total_score += max_sim;
    }

    return total_score;
}

std::vector<SearchHit> VaultEngine::searchMaxSim(
    const float* query_embeddings,
    uint32_t query_tokens,
    uint32_t top_k
) const {
    std::lock_guard<std::mutex> lock(mtx_);
    std::vector<SearchHit> hits;
    if (!mapped_ptr_ || !query_embeddings || query_tokens == 0 || top_k == 0) {
        return hits;
    }

    const uint32_t dim = header_.vector_dim;

    // Copy & Zig-SIMD normalize query vectors so cosine similarity is exact
    std::vector<float> norm_query(query_embeddings, query_embeddings + static_cast<size_t>(query_tokens) * dim);
    zig_l2_normalize_matrix(norm_query.data(), query_tokens, dim);

    for (const auto& item : index_) {
        if (!(item.flags & FLAG_ACTIVE) || (item.flags & FLAG_DELETED)) continue;

        BlockHeader bh{};
        std::memcpy(&bh, mapped_ptr_ + item.file_offset, sizeof(BlockHeader));
        if (bh.token_count == 0) continue;

        const size_t header_plus_text = sizeof(BlockHeader) + bh.title_len + bh.body_len;
        const size_t matrix_offset = alignUp(header_plus_text, NEON_ALIGNMENT);
        const float* doc_matrix = reinterpret_cast<const float*>(
            mapped_ptr_ + item.file_offset + matrix_offset
        );

        float score = computeMaxSimNEON(
            norm_query.data(),
            query_tokens,
            doc_matrix,
            bh.token_count,
            dim
        );

        score /= static_cast<float>(query_tokens);

        SearchHit hit{};
        hit.entry_id = bh.entry_id;
        hit.maxsim_score = score;
        hit.flags = bh.flags;
        hits.push_back(std::move(hit));
    }

    std::sort(hits.begin(), hits.end(), [](const SearchHit& a, const SearchHit& b) {
        return a.maxsim_score > b.maxsim_score;
    });

    if (hits.size() > top_k) {
        hits.resize(top_k);
    }

    for (auto& hit : hits) {
        for (const auto& item : index_) {
            if (item.entry_id == hit.entry_id) {
                BlockHeader bh{};
                std::memcpy(&bh, mapped_ptr_ + item.file_offset, sizeof(BlockHeader));
                const char* title_ptr = reinterpret_cast<const char*>(
                    mapped_ptr_ + item.file_offset + sizeof(BlockHeader)
                );
                const char* body_ptr = title_ptr + bh.title_len;
                hit.title.assign(title_ptr, bh.title_len);
                hit.body.assign(body_ptr, bh.body_len);
                break;
            }
        }
    }

    return hits;
}

} // namespace cbvault

// --- C-ABI Exports for Flutter dart:ffi ---

static char* allocFFIString(const std::string& str) {
    char* out = static_cast<char*>(std::malloc(str.size() + 1));
    if (out) {
        std::memcpy(out, str.data(), str.size());
        out[str.size()] = '\0';
    }
    return out;
}

static std::string escapeJsonC(const std::string& input) {
    std::ostringstream ss;
    for (unsigned char c : input) {
        switch (c) {
            case '"':  ss << "\\\""; break;
            case '\\': ss << "\\\\"; break;
            case '\n': ss << "\\n";  break;
            case '\r': ss << "\\r";  break;
            case '\t': ss << "\\t";  break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    ss << buf;
                } else {
                    ss << c;
                }
        }
    }
    return ss.str();
}

extern "C" {

bool cbvault_open(const char* path, uint16_t vector_dim) {
    if (!path) return false;
    return g_vault.open(path, vector_dim);
}

void cbvault_close() {
    g_vault.close();
}

uint64_t cbvault_append(const char* title, const char* body, const float* embeddings, uint32_t token_count, uint32_t flags) {
    if (!title || !body) return 0;
    return g_vault.appendEntry(title, body, embeddings, token_count, flags);
}

uint64_t cbvault_update(uint64_t old_id, const char* title, const char* body, const float* embeddings, uint32_t token_count, uint32_t flags) {
    if (!title || !body) return 0;
    return g_vault.updateEntry(old_id, title, body, embeddings, token_count, flags);
}

bool cbvault_delete(uint64_t entry_id) {
    return g_vault.deleteEntry(entry_id);
}

bool cbvault_set_flags(uint64_t entry_id, uint32_t flags) {
    return g_vault.setFlags(entry_id, flags);
}

char* cbvault_get_by_title(const char* title) {
    if (!title) return allocFFIString("{\"found\":false}");
    cbvault::VaultRecord rec{};
    if (!g_vault.getByTitle(title, rec)) {
        return allocFFIString("{\"found\":false}");
    }
    std::ostringstream ss;
    ss << "{\"found\":true,\"id\":" << rec.entry_id
       << ",\"hash\":" << rec.content_hash
       << ",\"flags\":" << rec.flags
       << ",\"title\":\"" << escapeJsonC(rec.title) << "\""
       << ",\"body\":\"" << escapeJsonC(rec.body) << "\"}";
    return allocFFIString(ss.str());
}

char* cbvault_list_keys() {
    auto items = g_vault.listActiveIndex();
    std::ostringstream ss;
    ss << "{\"count\":" << items.size() << ",\"entries\":[";
    for (size_t i = 0; i < items.size(); ++i) {
        if (i > 0) ss << ",";
        ss << "{\"id\":" << items[i].entry_id
           << ",\"hash\":" << items[i].content_hash
           << ",\"flags\":" << items[i].flags
           << ",\"title\":\"" << escapeJsonC(items[i].title) << "\"}";
    }
    ss << "]}";
    return allocFFIString(ss.str());
}

char* cbvault_search_maxsim(const float* query_embeddings, uint32_t query_tokens, uint32_t top_k) {
    if (!query_embeddings || query_tokens == 0) {
        return allocFFIString("{\"hits\":[]}");
    }
    auto hits = g_vault.searchMaxSim(query_embeddings, query_tokens, top_k);
    std::ostringstream ss;
    ss << "{\"hits\":[";
    for (size_t i = 0; i < hits.size(); ++i) {
        if (i > 0) ss << ",";
        ss << "{\"id\":" << hits[i].entry_id
           << ",\"score\":" << hits[i].maxsim_score
           << ",\"flags\":" << hits[i].flags
           << ",\"title\":\"" << escapeJsonC(hits[i].title) << "\""
           << ",\"body\":\"" << escapeJsonC(hits[i].body) << "\"}";
    }
    ss << "]}";
    return allocFFIString(ss.str());
}

void cbvault_free_string(char* ptr) {
    if (ptr) std::free(ptr);
}

} // extern "C"
