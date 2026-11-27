# Andén · Entrega del práctico

## Nota (decisión de arquitectura)

1. **Decisión:** el ViewModel guarda solo la identidad de la unidad seleccionada (`selectedId`, en `SavedStateHandle`) y deriva la ficha de la ronda vigente; el Repository es la única puerta a los datos: DTO anulable → validación de la ronda completa → SQLite, con marcas del usuario en una tabla aparte (`reviewed`, BD v2 con migración). Las dependencias se crean una sola vez en `AppContainer` y llegan por constructor.
2. **Síntoma que la motivó:** con G1-02 abierto en A, al actualizar a B la lista decía «Ascensor · 22%» pero la ficha seguía en «Recepción · 76%» (copia del objeto en el UiState); y la ronda `invalida` se guardaba sin validar (AMR-03 · 145 %) y persistía tras reiniciar.
3. **Prueba 1:** entrada ronda `a` → `b`; acción: abrir G1-02 y tocar «Actualizar flota»; resultado: la ficha muestra «Ascensor · Batería 22%». Con GO2-07 abierto, la ficha se cierra con «La ficha de GO2-07 se cerró: no está en la ronda.»
4. **Prueba 2:** entrada ronda `invalida`; acción: «Actualizar flota», luego cerrar la app y reabrir sin servidor; resultado: «Ronda rechazada: AMR-03 informa batería 145 % (fuera de 0..100). Se conserva la última copia válida.» y AMR-03 sigue en 85 % también después del reinicio.

## Evidencia (`evidencia/`)

| Consigna | Antes | Después |
|---|---|---|
| 1 · Solo batería baja | — (no existía) | `C1_filtro_activo_ficha_abierta.png` (1 de 3, 30 % excluido, ficha G1-02 abierta), `C1_filtro_tras_rotar.png`, `C1_filtro_off_sin_red.png` |
| 2 · Seguir una unidad | `02_fichaG102_rondaB_desactualizada.png`, `02b_fichaGO207_desaparecida_sigue_abierta.png` | `02_fichaG102_rondaB_actualizada.png`, `02b_fichaGO207_cerrada.png` |
| 3 · Recordar inspección | — (no existía) | `C3_marcada_doble_toque.png` («ya estaba marcada»), `C3_marca_tras_actualizar_B.png`, `C3_marca_tras_reinicio_sin_red.png` |
| 4 · Integridad | `04_invalida_aceptada_145.png`, `04b_reinicio_sin_red_145_persistido.png` | `04_invalida_rechazada.png`, `08_ronda_vacia.png` (vacía válida aceptada) |
| Errores y ciclo de vida | `06_process_death_ficha_perdida.png` | `01_sin_conexion.png`, `06_json_invalido.png`, `07_http_404.png`, `09_rotacion_ficha.png`, `10_process_death_ficha_restaurada.png` |

Las capturas `despues/01`–`10` y `02`/`02b`/`04` se tomaron con el commit de correcciones (antes de agregar el filtro y la marca); las `C1_*` y `C3_*`, con la versión final.
