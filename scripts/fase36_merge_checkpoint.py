#!/usr/bin/env python3
"""Anexa una seccion al checkpoint de FASE 36 y actualiza su tabla de estado.

    python scripts/fase36_merge_checkpoint.py <fichero-parcial.md> [ "ANTES::DESPUES" ... ]

Existe porque el checkpoint se escribe por bloques y el contenido lleva acentos, comillas,
backticks y tablas Markdown: pasarlo por una linea de shell lo rompe. Con un fichero se evita el
problema de citado por completo.

El fichero parcial se ELIMINA tras integrarlo, para no dejar residuos en el repositorio.
"""

from __future__ import annotations

import pathlib
import sys

CHECKPOINT = pathlib.Path(__file__).resolve().parent.parent / "docs" / "operations" / "FASE_36_CHECKPOINT_ES.md"


def main() -> int:
    if len(sys.argv) < 2:
        print(__doc__)
        return 2

    part = pathlib.Path(sys.argv[1])
    if not part.exists():
        print(f"no existe {part}")
        return 1

    text = CHECKPOINT.read_text(encoding="utf-8")

    # Sustituciones de la tabla de estado, en la forma "ANTES::DESPUES".
    for pair in sys.argv[2:]:
        before, _, after = pair.partition("::")
        if before not in text:
            print(f"AVISO: no se encontro en el checkpoint -> {before[:70]}")
            continue
        text = text.replace(before, after)

    CHECKPOINT.write_text(text.rstrip() + "\n\n" + part.read_text(encoding="utf-8"), encoding="utf-8")
    part.unlink()
    print(f"integrado {part.name}; el checkpoint tiene ahora {len(CHECKPOINT.read_text(encoding='utf-8').splitlines())} lineas")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
