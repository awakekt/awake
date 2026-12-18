// WebGPU validation tests run against the browser driver, including software adapters in CI.
// Chrome rather than ChromeHeadless: that launcher adds --disable-gpu, which leaves macOS with no
// WebGPU adapter at all. New headless keeps the GPU, and the swiftshader flag picks the software
// adapter where one is installed (Chrome 159+ on headless Linux also needs explicit SwiftShader
// and Vulkan opt-in flags, or navigator.gpu.requestAdapter() returns null).
const linuxFlags = process.platform === 'linux'
  ? [
      '--enable-unsafe-swiftshader',
      '--enable-features=Vulkan',
      '--use-angle=vulkan',
      '--use-vulkan=swiftshader',
      '--ignore-gpu-blocklist',
      '--disable-gpu-sandbox',
    ]
  : [];

config.customLaunchers = config.customLaunchers || {};
config.customLaunchers.AwakeWebGpuHeadless = {
  base: 'Chrome',
  // gc and a byte-exact heap size, for the frame budgets' heap measurement.
  flags: [
    '--headless=new',
    '--enable-unsafe-webgpu',
    '--use-webgpu-adapter=swiftshader',
    ...linuxFlags,
    '--js-flags=--expose-gc',
    '--enable-precise-memory-info',
  ],
};
config.browsers = ['AwakeWebGpuHeadless'];
