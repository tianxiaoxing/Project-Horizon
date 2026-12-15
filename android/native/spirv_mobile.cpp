// SPDX-License-Identifier: MIT
#include <spirv-tools/optimizer.hpp>
#include <cstring>
#include <cstdlib>

extern "C" __attribute__((visibility("default")))
void* hnr_optimize_spirv(const uint32_t* input, int bytes, int* size, int live) {
    if (!input || bytes < 20 || bytes % 4 || !size) return nullptr;
    spvtools::Optimizer opt(SPV_ENV_VULKAN_1_2);
    if (live) {
        // Keep the inlining, SSA and cleanup needed by the Adreno driver.
        // Full performance optimization runs during cache preparation.
        opt.RegisterPass(spvtools::CreateMergeReturnPass())
           .RegisterPass(spvtools::CreateInlineExhaustivePass())
           .RegisterPass(spvtools::CreateSSARewritePass())
           .RegisterPass(spvtools::CreateRedundancyEliminationPass())
           .RegisterPass(spvtools::CreateSimplificationPass())
           .RegisterPass(spvtools::CreateIfConversionPass())
           .RegisterPass(spvtools::CreateAggressiveDCEPass())
           .RegisterPass(spvtools::CreateBlockMergePass())
           .RegisterPass(spvtools::CreateRedundancyEliminationPass());
    } else {
        opt.RegisterPerformancePasses();
    }
    std::vector<uint32_t> result;
    if (!opt.Run(input, bytes/4, &result) || result.empty() || result.size() > INT32_MAX/4) return nullptr;
    *size = static_cast<int>(result.size()*4);
    void* data = std::malloc(*size);
    if (data) std::memcpy(data, result.data(), *size);
    return data;
}

extern "C" __attribute__((visibility("default")))
void hnr_free_spirv(void* data) { std::free(data); }
