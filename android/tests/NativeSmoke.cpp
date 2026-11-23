// SPDX-License-Identifier: MIT
#include "runtime.hpp"
#include <cstdint>
#include <fstream>
#include <iostream>
#include <iterator>
#include <vector>

int main(int argc, char** argv) {
    if (argc != 2) return 2;
    std::ifstream file(argv[1], std::ios::binary);
    if (!file) return 3;
    std::vector<uint8_t> image{std::istreambuf_iterator<char>(file), std::istreambuf_iterator<char>()};
    hnr::ExitPlan plan;
    const auto fault = hnr::compile_exit_plan(image.data(), image.size(), plan);
    if (fault != hnr::Fault::none) {
        std::cerr << hnr::fault_name(fault) << '\n';
        return 4;
    }
    uint32_t exit_code = 0;
    const auto native_fault = hnr::execute_exit_plan_arm64(plan, exit_code);
    if (native_fault != hnr::Fault::none) {
        std::cerr << hnr::fault_name(native_fault) << '\n';
        return 5;
    }
    if (exit_code != 42 || hnr::interpret_exit_plan(plan) != exit_code) return 6;

    // Replacing the exit with another SVC must be rejected before mapping code.
    constexpr size_t svc = 0x88;
    image.at(svc) = 0x01;
    if (hnr::compile_exit_plan(image.data(), image.size(), plan) != hnr::Fault::syscall ||
        !plan.code.empty()) return 7;
    std::cout << "PASS: ARM64 RW-to-RX NRO arithmetic returned 42. Unsupported SVC rejected.\n";
}
