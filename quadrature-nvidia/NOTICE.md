# quadrature-nvidia

This module's own code is licensed under the [MIT License](LICENSE) (SPDX `MIT`), unlike the rest of Quadrature,
which is licensed under the Apache License 2.0 (decision D19). The Apache License does not cover it, and the MIT
License covers only code of this module's own, never NVIDIA's material.

The module contains no NVIDIA SDK material. It names NGX's values by symbols of its own; the build reads their
numbers from the headers of a DLSS SDK the builder supplies (`-PdlssSdk`), a pinned copy accepted under NVIDIA's
terms by themselves. Built without the SDK, its JAR holds no NVIDIA material, reports DLSS unavailable, and may be
distributed on its own. The NGX shim library, NVIDIA's runtimes, and a JAR built with the SDK's values ship only
inside Quadrature's releases, under NVIDIA's terms.

Its JAR embeds LWJGL's Vulkan binding (Lightweight Java Game Library, https://www.lwjgl.org,
BSD 3-Clause License), and carries LWJGL's license as `META-INF/LICENSE-lwjgl.txt` ([LICENSE-lwjgl.txt](LICENSE-lwjgl.txt)).
