# Merges several static archives plus extra object files into one archive.
#
# Invoked as: cmake -DAR=<ar> -DOUTPUT=<out.a> -DWORK_DIR=<dir>
#                  -DARCHIVES=<a1.a;a2.a> -DOBJECTS=<o1.o;o2.o>
#                  -P merge_archives.cmake
#
# Members are extracted into per-archive directories and re-archived with
# their basenames. libFLAC, libogg and the Kotlin bridge have unique source
# basenames, so this is safe.

if(NOT DEFINED AR OR NOT DEFINED OUTPUT OR NOT DEFINED WORK_DIR)
    message(FATAL_ERROR "merge_archives.cmake requires AR, OUTPUT and WORK_DIR")
endif()

get_filename_component(_out_dir "${OUTPUT}" DIRECTORY)
file(MAKE_DIRECTORY "${_out_dir}")
file(REMOVE_RECURSE "${WORK_DIR}")
file(MAKE_DIRECTORY "${WORK_DIR}")

set(_objects ${OBJECTS})
set(_index 0)
foreach(_archive IN LISTS ARCHIVES)
    set(_dir "${WORK_DIR}/archive_${_index}")
    file(MAKE_DIRECTORY "${_dir}")
    execute_process(
        COMMAND "${AR}" x "${_archive}"
        WORKING_DIRECTORY "${_dir}"
        RESULT_VARIABLE _result
    )
    if(NOT _result EQUAL 0)
        message(FATAL_ERROR "Failed to extract ${_archive} with ${AR}")
    endif()
    file(GLOB_RECURSE _extracted "${_dir}/*.o" "${_dir}/*.obj")
    list(APPEND _objects ${_extracted})
    math(EXPR _index "${_index} + 1")
endforeach()

if(NOT _objects)
    message(FATAL_ERROR "merge_archives.cmake: nothing to archive")
endif()

file(REMOVE "${OUTPUT}")
execute_process(
    COMMAND "${AR}" rcs "${OUTPUT}" ${_objects}
    RESULT_VARIABLE _result
)
if(NOT _result EQUAL 0)
    message(FATAL_ERROR "Failed to create ${OUTPUT} with ${AR}")
endif()
