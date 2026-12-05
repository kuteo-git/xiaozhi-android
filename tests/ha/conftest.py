import os
import sys

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..")))

import custom_components.r1_player  # noqa: E402,F401  the loader finds the integration by import
