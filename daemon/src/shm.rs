use crate::error::DaemonError;
use crate::ffi;
use crate::protocol::{
    RelicSharedRingHeader, RELIC_PROTO_MAGIC, RELIC_PROTO_VERSION, RELIC_RING_CAPACITY,
    RELIC_RING_MASK,
};
use std::marker::PhantomData;
use std::os::fd::RawFd;
use std::sync::atomic::{AtomicU32, Ordering};

pub struct SharedSpscRing<T: Copy> {
    fd: RawFd,
    ptr: *mut u8,
    size: usize,
    _marker: PhantomData<T>,
}

unsafe impl<T: Copy + Send> Send for SharedSpscRing<T> {}
unsafe impl<T: Copy + Sync> Sync for SharedSpscRing<T> {}

impl<T: Copy> SharedSpscRing<T> {
    pub fn create(name: &str) -> Result<Self, DaemonError> {
        let header_size = std::mem::size_of::<RelicSharedRingHeader>();
        let data_size = std::mem::size_of::<T>() * RELIC_RING_CAPACITY;
        let total = header_size + data_size;
        let fd = ffi::create_memfd(name, total)?;
        let ptr = match ffi::mmap_rw(fd, total) {
            Ok(p) => p,
            Err(e) => {
                ffi::close_fd(fd);
                return Err(e);
            }
        };
        unsafe {
            let hdr = &mut *(ptr as *mut RelicSharedRingHeader);
            hdr.magic = RELIC_PROTO_MAGIC;
            hdr.version = u32::from(RELIC_PROTO_VERSION);
            hdr.capacity = RELIC_RING_CAPACITY as u32;
            hdr.entry_size = std::mem::size_of::<T>() as u32;
            hdr.write_index = 0;
            hdr.read_index = 0;
        }
        Ok(Self {
            fd,
            ptr,
            size: total,
            _marker: PhantomData,
        })
    }

    pub fn raw_fd(&self) -> RawFd {
        self.fd
    }

    fn write_idx_atomic(&self) -> &AtomicU32 {
        unsafe {
            let hdr = self.ptr as *const RelicSharedRingHeader;
            &*std::ptr::addr_of!((*hdr).write_index).cast::<AtomicU32>()
        }
    }

    fn read_idx_atomic(&self) -> &AtomicU32 {
        unsafe {
            let hdr = self.ptr as *const RelicSharedRingHeader;
            &*std::ptr::addr_of!((*hdr).read_index).cast::<AtomicU32>()
        }
    }

    fn slot_ptr(&self, idx: usize) -> *mut T {
        let base = unsafe { self.ptr.add(std::mem::size_of::<RelicSharedRingHeader>()) } as *mut T;
        unsafe { base.add(idx & RELIC_RING_MASK) }
    }

    pub fn try_push(&self, value: T) -> bool {
        let w = self.write_idx_atomic().load(Ordering::Relaxed) as usize;
        let next = (w + 1) & RELIC_RING_MASK;
        if next == self.read_idx_atomic().load(Ordering::Acquire) as usize {
            return false;
        }
        unsafe {
            std::ptr::write(self.slot_ptr(w), value);
        }
        self.write_idx_atomic().store(next as u32, Ordering::Release);
        true
    }

    pub fn try_pop(&self) -> Option<T> {
        let r = self.read_idx_atomic().load(Ordering::Relaxed) as usize;
        if r == self.write_idx_atomic().load(Ordering::Acquire) as usize {
            return None;
        }
        let val = unsafe { std::ptr::read(self.slot_ptr(r)) };
        let next = (r + 1) & RELIC_RING_MASK;
        self.read_idx_atomic().store(next as u32, Ordering::Release);
        Some(val)
    }
}

impl<T: Copy> Drop for SharedSpscRing<T> {
    fn drop(&mut self) {
        ffi::munmap_rw(self.ptr, self.size);
        ffi::close_fd(self.fd);
    }
}
