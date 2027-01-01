# SPDX-License-Identifier: GPL-3.0-or-later
# Reuse both generated API declarations. TDLib's sources and build targets stay unmodified.
function(flux_prepare_td)
  if(TARGET tdcore AND CMAKE_CROSSCOMPILING)
    target_precompile_headers(tdcore PRIVATE <td/telegram/td_api.h> <td/telegram/telegram_api.h>)
  endif()
endfunction()
cmake_language(DEFER CALL flux_prepare_td)
